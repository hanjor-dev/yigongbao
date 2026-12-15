-- MySQL 8.0.16+。在单一 mysql 客户端连接中执行整份文件，遇错退出，禁止 --force。
-- 默认直接写入全库：备份并暂停生产/设计/库存写入，在目标业务库的新连接中运行整份文件即可。
-- 回执 APPLIED 的 repaired_cards 为已提交卡数；NO_ELIGIBLE_CHANGES 表示本次没有可写入的变更。
-- 仅修复指定订单时，先 SET @merge_order='订单流水号'; 再执行整份文件。
-- 可选只读预演：先 SET @merge_apply=0; 再执行整份文件。此开关只对本次执行有效。
-- 批量执行只处理 READY，跳过需历史清单的卡；输入过人工映射、计数或重量的连接仅支持按单修复。
-- 合格的待入库/已出库件，如状态、原计数和保留件的质检/出库凭据吻合，直接按成品数归并。
-- 所有阶段只保留一条有效生产产品；退休旧件只改 is_deleted，原始编号、UDI、质检和出入库历史仍可追溯。
-- 成品重量：唯一旧件或唯一原件加已核实的 11/29 补录模型沿用原重；完整分件求和，其他部分缺重留 NULL。
-- 12/14 副本已核实的 58 张出库卡须再次通过逐件校验。45 按建卡版本补三模型，950 保留原状。
-- 人工处理暂缓卡：指定订单并用 @merge_apply=0 初始化临时表，再在同一连接填入核实结果并执行脚本。
-- INSERT INTO merge_manual (old_id,keep_id) VALUES (101,101),(102,101);
--   多份同款且各文件都有旧件时，列出该设计行的所有旧件，保留件映射到自身；避免按编号排名猜配套。
-- INSERT INTO merge_verified_weights (keep_id,total_weight) VALUES (101,12.34);
--   已由本脚本合并的历史件也可单独核重：重跑只写保留件的新重量并刷新卡片文件，原始分件重量不动。
-- INSERT INTO merge_review_cards (card_id,qualified_count,unqualified_count) VALUES (11,1,0);
--   确认这张卡的保留编号/状态代表实物，核实保留的 UDI、历史标签和仓储记录、合格/不合格计数；
--   不合格数可能包含返工历史，请核对历史记录，不按现态机械折算。
-- INSERT INTO merge_verified_models (card_id,design_id,keep_id,file_id,file_name,sort_order,old_id)
-- VALUES (11,21,101,31,'模型甲.stl',0,101),(11,21,101,32,'模型乙.stl',1,NULL);
--   设计来源已改/删除、同时缺失部分旧件等情况，按归档设计包/领料单/标签提供整卡完整历史清单，
--   包含同卡单文件产品和每一套副本；从未生成的模型旧件填 NULL。此清单取代该卡当前设计推断。
--   同卡同一设计行的各套副本须列出相同的文件 ID、文件名和排序。
--   EXISTING_MODEL_MAP 默认不改动。旧版只写入部分明细时，用完整清单和计数重跑，
--   已保存的映射必须与清单一致；已有编号/重量快照不得覆盖，只允许追加缺失的模型。
-- 取消先前的人工输入可手工 DELETE 对应临时表行；断开连接自动清空。客户端报错须 ROLLBACK 并断开重开。
SET @merge_apply=COALESCE(@merge_apply,1), @merge_order=NULLIF(TRIM(@merge_order),'');

CREATE TEMPORARY TABLE IF NOT EXISTS merge_manual (old_id BIGINT PRIMARY KEY,keep_id BIGINT NOT NULL);
CREATE TEMPORARY TABLE IF NOT EXISTS merge_verified_weights (
    keep_id BIGINT PRIMARY KEY,total_weight DECIMAL(10,2) NOT NULL CHECK(total_weight>=0));
CREATE TEMPORARY TABLE IF NOT EXISTS merge_review_cards (
    card_id BIGINT PRIMARY KEY,qualified_count INT NOT NULL CHECK(qualified_count>=0),
    unqualified_count INT NOT NULL CHECK(unqualified_count>=0));
CREATE TEMPORARY TABLE IF NOT EXISTS merge_verified_models (
    card_id BIGINT NOT NULL,design_id BIGINT NOT NULL,keep_id BIGINT NOT NULL,file_id BIGINT NOT NULL,
    file_name VARCHAR(256) NOT NULL,sort_order INT NOT NULL CHECK(sort_order>=0),old_id BIGINT NULL,
    PRIMARY KEY(card_id,keep_id,file_id), UNIQUE KEY (old_id), UNIQUE KEY(card_id,keep_id,sort_order));

SET @merge_bulk=COALESCE(@merge_apply_all,1)=1 AND @merge_order IS NULL;
SET @has_manual_inputs=EXISTS(SELECT 1 FROM merge_manual) OR EXISTS(SELECT 1 FROM merge_verified_models)
                    OR EXISTS(SELECT 1 FROM merge_review_cards) OR EXISTS(SELECT 1 FROM merge_verified_weights);
SET @merge_lock=CONCAT('merge-models:',SHA1(DATABASE()));
SET @merge_write=IF(@merge_apply=1 AND (@merge_order IS NOT NULL OR (@merge_bulk AND NOT @has_manual_inputs)),
                    GET_LOCK(@merge_lock,0),0);

SET @has_model_table=EXISTS(SELECT 1 FROM information_schema.tables
    WHERE table_schema=DATABASE() AND table_name='production_product_model');
SET @model_ddl=IF(@has_model_table,'DO 0',CONCAT('CREATE ',IF(@merge_write=1,'','TEMPORARY '),
'TABLE production_product_model (
    production_product_id BIGINT NOT NULL, design_product_id BIGINT NOT NULL, print_file_id BIGINT NOT NULL,
    file_name VARCHAR(256) NOT NULL, sort_order INT NOT NULL, legacy_product_id BIGINT NULL,
    legacy_product_no VARCHAR(50) NULL, legacy_weight DECIMAL(10,2) NULL,
    PRIMARY KEY (production_product_id,print_file_id), UNIQUE KEY uk_legacy_product (legacy_product_id),
    KEY idx_legacy_number (legacy_product_no)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4'));
PREPARE model_ddl FROM @model_ddl;
EXECUTE model_ddl;
DEALLOCATE PREPARE model_ddl;

START TRANSACTION WITH CONSISTENT SNAPSHOT;
-- 旧版也有非器械设计卡。以建卡来源区分；加工申请卡和加工申请件不参与。
CREATE TEMPORARY TABLE merge_scope AS
SELECT r.id AS card_id,o.order_code,r.record_no,r.status AS card_status,r.design_package_id,r.product_id,
       r.order_id,r.create_time,r.total_product_count,r.qualified_count,r.unqualified_count,
       0 AS use_archived_design
FROM production_record r JOIN order_main o ON o.id=r.order_id AND o.is_deleted=0
WHERE r.is_deleted=0 AND r.processing_application_id IS NULL AND (r.design_package_id IS NOT NULL
  OR EXISTS(SELECT 1 FROM merge_verified_models v WHERE v.card_id=r.id)
  OR EXISTS(SELECT 1 FROM production_product p JOIN merge_verified_weights w ON w.keep_id=p.id
            WHERE p.production_record_id=r.id AND p.is_deleted=0))
  AND (@merge_order IS NULL OR o.order_code=CAST(@merge_order AS BINARY));
-- PR-000045 建卡后设计 70（白色）改为 79（透明）。仅在原始成品、两个版本及有序文件完全吻合时，
-- 使用建卡时的设计 70。不能将此例外推广到设计拆分或后来再次变更的卡。
UPDATE merge_scope c
JOIN production_product p ON p.production_record_id=c.card_id AND p.id=63 AND p.print_file_id=105 AND p.is_deleted=0
JOIN design_product old_d ON old_d.id=70 AND old_d.is_deleted=1 AND old_d.color_name='白色'
JOIN design_product new_d ON new_d.id=79 AND new_d.is_deleted=0 AND new_d.color_name='透明'
SET c.use_archived_design=1
WHERE c.card_id=45 AND c.record_no='PR-000045' AND c.order_id=99 AND c.design_package_id=53 AND c.product_id=16
  AND c.card_status=6030 AND c.total_product_count=1 AND p.weight=6.73
  AND old_d.package_id=c.design_package_id AND old_d.order_id=c.order_id AND old_d.product_id=c.product_id
  AND new_d.package_id=c.design_package_id AND new_d.order_id=c.order_id AND new_d.product_id=c.product_id
  AND old_d.quantity=1 AND new_d.quantity=1 AND old_d.spec_id=new_d.spec_id
  AND old_d.create_time<=c.create_time AND old_d.update_time>=c.create_time AND new_d.create_time>=c.create_time
  AND (SELECT COUNT(*) FROM design_product d WHERE d.package_id=c.design_package_id
       AND d.product_id=c.product_id AND d.is_deleted=0)=1
  AND (SELECT COUNT(*) FROM design_product_file WHERE design_product_id IN (70,79))=6
  AND (SELECT COUNT(DISTINCT f.package_file_id) FROM design_product_file f JOIN design_product_file g
       ON g.design_product_id=79 AND g.is_deleted=0 AND g.package_file_id=f.package_file_id
       AND g.sort_order=f.sort_order AND BINARY g.package_file_name=BINARY f.package_file_name
       WHERE f.design_product_id=70 AND f.is_deleted=1 AND f.package_file_id IN (105,106,107)
         AND f.sort_order=f.package_file_id-105)=3;

CREATE TEMPORARY TABLE merge_design AS
SELECT c.card_id,d.id AS design_id,d.quantity,f.package_file_id AS file_id,f.package_file_name AS file_name,
       d.product_name,d.spec_name,d.cert_no,d.material_name,d.color_name,
       ROW_NUMBER() OVER (PARTITION BY c.card_id,d.id ORDER BY f.sort_order,f.id)-1 AS sort_order,
       COUNT(f.id) OVER (PARTITION BY c.card_id,d.id) AS file_count,
       COUNT(*) OVER (PARTITION BY c.card_id,f.package_file_id) AS file_owners,
       (c.use_archived_design=0 AND COALESCE(GREATEST(d.create_time,d.update_time,f.create_time,f.update_time)>c.create_time,1)) AS source_changed
FROM merge_scope c
JOIN design_package pkg ON pkg.id=c.design_package_id AND pkg.order_id=c.order_id AND pkg.is_deleted=0
JOIN design_product d ON d.package_id=pkg.id AND d.order_id=c.order_id AND d.product_id=c.product_id
 AND ((c.use_archived_design=0 AND d.is_deleted=0) OR (c.use_archived_design=1 AND d.id=70))
LEFT JOIN design_product_file f ON f.design_product_id=d.id AND f.is_deleted=c.use_archived_design;

CREATE TEMPORARY TABLE merge_targets AS
SELECT c.*,v.card_id IS NOT NULL AS verified_manifest,
       EXISTS(SELECT 1 FROM design_product d LEFT JOIN design_product_file f ON f.design_product_id=d.id
              WHERE d.package_id=c.design_package_id AND d.order_id=c.order_id AND d.product_id=c.product_id
              AND ((d.is_deleted<>0 AND (d.update_time IS NULL OR d.update_time>=c.create_time))
                OR (f.is_deleted<>0 AND (f.update_time IS NULL OR f.update_time>=c.create_time)))) AS deleted_design
FROM merge_scope c LEFT JOIN (SELECT DISTINCT card_id FROM merge_verified_models) v ON v.card_id=c.card_id
WHERE EXISTS(SELECT 1 FROM merge_design d WHERE d.card_id=c.card_id AND d.file_count>1)
   OR EXISTS(SELECT 1 FROM merge_review_cards h WHERE h.card_id=c.card_id)
   OR EXISTS(SELECT 1 FROM production_product p JOIN merge_verified_weights w ON w.keep_id=p.id
             WHERE p.production_record_id=c.card_id AND p.is_deleted=0)
   OR EXISTS(SELECT 1 FROM design_product d JOIN design_product_file f ON f.design_product_id=d.id
             WHERE d.package_id=c.design_package_id AND d.order_id=c.order_id AND d.product_id=c.product_id
             GROUP BY d.id HAVING COUNT(*)>1)
   OR v.card_id IS NOT NULL;
CREATE TEMPORARY TABLE merge_pieces AS
SELECT p.*,ROW_NUMBER() OVER (PARTITION BY p.production_record_id,p.print_file_id ORDER BY p.id) AS copy_pos,
       -- 11/29 批次为 668 件。create_time 是生产库保存的本地 DATETIME。
       (p.id BETWEEN 6172 AND 6839 AND p.create_by IS NULL AND p.create_time='2026-11-29 00:25:14'
        AND p.weight IS NULL AND p.udi_code IS NULL AND p.udi_di IS NULL AND p.udi_pi IS NULL
        AND p.udi_generate_time IS NULL) AS legacy_fill
FROM production_product p JOIN merge_targets t ON t.card_id=p.production_record_id
WHERE p.is_deleted=0 OR (t.verified_manifest=1 AND EXISTS
    (SELECT 1 FROM merge_verified_models v WHERE v.card_id=t.card_id AND v.old_id=p.id));
CREATE TEMPORARY TABLE merge_existing AS
SELECT p.production_record_id AS card_id,m.* FROM production_product_model m JOIN production_product p
  ON p.id=m.production_product_id JOIN merge_targets t ON t.card_id=p.production_record_id;
CREATE TEMPORARY TABLE merge_anchors AS
SELECT d.card_id,d.design_id,p.id AS first_id,p.copy_pos FROM merge_design d
JOIN merge_pieces p ON p.production_record_id=d.card_id AND p.print_file_id=d.file_id WHERE d.sort_order=0;
CREATE TEMPORARY TABLE merge_auto AS
SELECT d.card_id,d.design_id,COALESCE(m.keep_id,a.first_id) AS keep_id,d.file_id,d.file_name,d.sort_order,p.id AS old_id,
       d.quantity,d.file_count,d.file_owners,m.old_id IS NOT NULL AS manual_pair,
       (d.source_changed OR (p.id IS NOT NULL AND NOT ((p.file_name <=> BINARY d.file_name)
        AND (p.product_name <=> BINARY d.product_name) AND (p.spec_name <=> BINARY d.spec_name)
        AND (p.cert_no <=> BINARY d.cert_no) AND (p.material_name <=> BINARY d.material_name)
        AND (p.color_name <=> BINARY d.color_name)))) AS source_changed
FROM merge_design d JOIN merge_targets t ON t.card_id=d.card_id AND t.verified_manifest=0
LEFT JOIN merge_anchors a ON a.card_id=d.card_id AND a.design_id=d.design_id
LEFT JOIN merge_pieces p ON p.production_record_id=d.card_id AND p.print_file_id=d.file_id AND p.copy_pos=a.copy_pos
LEFT JOIN merge_manual m ON m.old_id=p.id;

CREATE TEMPORARY TABLE merge_plan AS
SELECT a.* FROM merge_auto a
UNION ALL
SELECT v.card_id,v.design_id,v.keep_id,v.file_id,CONVERT(v.file_name USING utf8mb4) COLLATE utf8mb4_bin,v.sort_order,v.old_id,
       NULL,NULL,1,1,
       (d.id IS NOT NULL AND (d.order_id<>t.order_id OR d.product_id<>t.product_id
           OR (t.design_package_id IS NOT NULL AND d.package_id<>t.design_package_id)))
       OR (f.id IS NOT NULL AND ((t.design_package_id IS NOT NULL AND f.package_id<>t.design_package_id)
           OR (d.id IS NOT NULL AND f.package_id<>d.package_id)
           OR (pkg.id IS NOT NULL AND pkg.order_id<>t.order_id)
           OR (t.design_package_id IS NULL AND pkg.id IS NULL AND d.id IS NULL)))
FROM merge_verified_models v JOIN merge_targets t ON t.card_id=v.card_id
LEFT JOIN design_product d ON d.id=v.design_id LEFT JOIN design_package_file f ON f.id=v.file_id
LEFT JOIN design_package pkg ON pkg.id=f.package_id;
CREATE TEMPORARY TABLE merge_members AS
SELECT a.*,p.product_no,IF(e.legacy_product_id IS NULL,p.weight,e.legacy_weight) AS weight,
       p.legacy_fill,p.create_time AS piece_created,
       p.is_deleted AS was_deleted,e.production_product_id IS NOT NULL AS pre_mapped,
       p.status AS old_status,p.qc_result,p.current_process_type,p.udi_code,
       p.warehouse_in_time,p.warehouse_out_time,
       (a.old_id IS NOT NULL AND (p.id IS NULL OR p.production_record_id<>a.card_id OR p.print_file_id<>a.file_id))
          AS invalid_old,
       (p.processing_item_id IS NOT NULL) AS application_item,
       (p.status NOT IN ('pending','in_process') OR p.udi_code IS NOT NULL OR p.udi_di IS NOT NULL
        OR p.udi_pi IS NOT NULL OR p.udi_generate_time IS NOT NULL OR p.qc_result IS NOT NULL
        OR p.qc_time IS NOT NULL OR p.qc_user_id IS NOT NULL OR p.qc_remark IS NOT NULL
        OR p.warehouse_in_time IS NOT NULL OR p.warehouse_in_user_id IS NOT NULL OR p.warehouse_in_remark IS NOT NULL
        OR p.warehouse_out_time IS NOT NULL OR p.warehouse_out_user_id IS NOT NULL OR p.warehouse_out_remark IS NOT NULL)
          AS has_trace
FROM merge_plan a LEFT JOIN merge_pieces p ON p.id=a.old_id
LEFT JOIN merge_existing e ON e.production_product_id=a.keep_id AND e.print_file_id=a.file_id;
-- 若有多套同款，被标号、称重或进入生产的旧件绝不能仅按产品 ID 顺序配套。
CREATE TEMPORARY TABLE merge_design_checks AS
SELECT card_id,design_id,
       COUNT(DISTINCT IF(sort_order=0,old_id,NULL)) AS first_qty,
       COUNT(DISTINCT keep_id) AS finished_qty,
       SUM(old_id IS NOT NULL AND sort_order>0) AS extra_pieces,
       SUM(old_id IS NOT NULL AND NOT manual_pair) AS unpaired,
       SUM(manual_pair) AS paired,
       MAX(product_no IS NOT NULL OR weight IS NOT NULL OR current_process_type IS NOT NULL OR old_status<>'pending')
           AS identified
FROM merge_members GROUP BY card_id,design_id;

CREATE TEMPORARY TABLE merge_manifest_checks AS
SELECT f.card_id,f.design_id,
       MAX(f.copies<>d.finished_qty OR f.name_count<>1 OR f.sort_count<>1) AS inconsistent
FROM (SELECT card_id,design_id,file_id,COUNT(DISTINCT keep_id) AS copies,
             COUNT(DISTINCT CAST(file_name AS BINARY)) AS name_count,COUNT(DISTINCT sort_order) AS sort_count
      FROM merge_verified_models GROUP BY card_id,design_id,file_id) f
JOIN merge_design_checks d ON d.card_id=f.card_id AND d.design_id=f.design_id
GROUP BY f.card_id,f.design_id;

CREATE TEMPORARY TABLE merge_sets AS
SELECT m.card_id,m.design_id,m.keep_id,COUNT(*) AS model_count,COUNT(m.old_id) AS old_pieces,
       (COUNT(*)>1 AND SUM(CASE
          WHEN m.old_id=m.keep_id AND m.sort_order=0 AND m.weight>0
               AND m.piece_created<'2026-11-29 00:25:14' THEN 1
          WHEN m.old_id<>m.keep_id AND m.sort_order>0 AND m.legacy_fill=1 AND m.weight IS NULL THEN 1
          ELSE 0 END)=COUNT(*) AND COUNT(m.weight)=1) AS inherit_original,
       COUNT(IF(m.was_deleted=0,1,NULL)) AS active_pieces,SUM(m.pre_mapped) AS pre_mapped,
       COUNT(m.weight) AS weighed,MIN(m.weight) AS min_weight,SUM(m.weight) AS weight_sum,
       MAX(m.has_trace) AS has_trace,MAX(m.source_changed) AS source_changed,
       MAX(m.old_status)<>MIN(m.old_status) OR COUNT(DISTINCT m.current_process_type)>1
         OR COUNT(m.current_process_type) NOT IN (0,COUNT(m.old_id)) AS mixed_state,
       CASE WHEN MAX(v.inconsistent)=1 THEN 'INCONSISTENT_VERIFIED_MODEL_SETS'
            WHEN m.keep_id IS NULL OR MAX(m.invalid_old)=1 OR MAX(m.application_item)=1
              OR COUNT(IF(m.old_id=m.keep_id AND m.was_deleted=0,1,NULL))<>1 OR COUNT(DISTINCT m.file_id)<>COUNT(*)
              OR MIN(m.file_name IS NOT NULL AND TRIM(m.file_name)<>'')=0 OR MAX(m.file_owners)>1
            THEN 'INVALID_MEMBERS_OR_FILES'
            WHEN MAX(m.file_count) IS NOT NULL AND
                 (MAX(m.quantity)<1 OR MAX(ch.first_qty)<>MAX(m.quantity) OR MAX(ch.finished_qty)<>MAX(m.quantity)
                  OR COUNT(*)<>MAX(m.file_count)) THEN 'VERIFY_HISTORICAL_MANIFEST'
            WHEN MAX(m.file_count) IS NOT NULL AND COUNT(m.old_id)<>COUNT(*) AND MAX(ch.extra_pieces)>0
            THEN 'VERIFY_HISTORICAL_MANIFEST'
            WHEN MAX(m.file_count)>1 AND MAX(m.quantity)>1 AND MAX(ch.extra_pieces)>0
                 AND MAX(ch.identified)=1 AND MAX(ch.unpaired)>0 THEN 'CONFIRM_COPY_MEMBERS'
            WHEN MAX(ch.paired)>0 AND MAX(ch.unpaired)>0 THEN 'INCOMPLETE_MANUAL_MAP'
            WHEN SUM(m.product_no IS NOT NULL AND TRIM(m.product_no)<>'')>0
                 AND COUNT(IF(m.old_id=m.keep_id AND TRIM(m.product_no)<>'',1,NULL))=0 THEN 'CHOOSE_NUMBERED_PARENT'
            WHEN MAX(m.source_changed)=1 THEN 'VERIFY_HISTORICAL_MANIFEST'
            ELSE 'READY' END AS member_decision
FROM merge_members m JOIN merge_design_checks ch ON ch.card_id=m.card_id AND ch.design_id=m.design_id
LEFT JOIN merge_manifest_checks v ON v.card_id=m.card_id AND v.design_id=m.design_id
GROUP BY m.card_id,m.design_id,m.keep_id;

CREATE TEMPORARY TABLE merge_results AS
SELECT s.*,k.product_no AS keep_number,k.status AS keep_status,k.qc_result AS keep_qc,
       k.qc_time AS keep_qc_time,k.warehouse_out_time AS keep_out_time,
       CASE WHEN w.keep_id IS NOT NULL THEN w.total_weight
            WHEN s.min_weight<0 OR s.weight_sum>99999999.99 THEN NULL
            WHEN s.old_pieces=1 OR s.inherit_original OR s.weighed=s.model_count THEN s.weight_sum ELSE NULL END AS total_weight,
       CASE WHEN w.keep_id IS NOT NULL THEN 'REVIEWED_TOTAL'
            WHEN s.min_weight<0 OR s.weight_sum>99999999.99 THEN 'WEIGHT_PENDING'
            WHEN s.old_pieces=1 THEN 'SINGLE_ORIGINAL'
            WHEN s.inherit_original THEN 'INHERIT_ORIGINAL'
            WHEN s.weighed=0 THEN 'UNRECORDED' WHEN s.weighed<s.model_count THEN 'WEIGHT_PENDING'
            ELSE 'SUM_COMPLETE_MODEL_WEIGHTS' END AS weight_basis
FROM merge_sets s LEFT JOIN merge_pieces k ON k.id=s.keep_id
LEFT JOIN merge_verified_weights w ON w.keep_id=s.keep_id;

CREATE TEMPORARY TABLE merge_actual AS
SELECT t.card_id,COUNT(DISTINCT IF(p.is_deleted=0,p.id,NULL)) AS active_count,
       COUNT(DISTINCT IF(p.is_deleted<>0,p.id,NULL)) AS deleted_count,COUNT(m.print_file_id) AS mapped,
       MAX(p.processing_item_id IS NOT NULL) AS application_item,
       MIN(CASE WHEN p.qc_result='pass' AND ((t.card_status=6010 AND p.status='pending_warehouse_in'
                       AND p.warehouse_out_time IS NULL) OR (t.card_status=6030 AND p.status='warehouse_out'))
                THEN 1 ELSE 0 END) AS all_at_passed_warehouse_stage,
       COUNT(DISTINCT IF(p.warehouse_out_time IS NOT NULL,p.id,NULL)) AS shipped_with_time,
       MIN(CASE WHEN p.udi_code IS NULL AND p.udi_di IS NULL AND p.udi_pi IS NULL AND p.udi_generate_time IS NULL
                     AND TRIM(p.product_no)<>'' AND p.warehouse_in_time IS NOT NULL AND p.warehouse_in_user_id IS NOT NULL
                     AND p.warehouse_out_time>=p.warehouse_in_time AND p.warehouse_out_user_id IS NOT NULL
                     AND (piece.legacy_fill=1 OR (p.qc_time IS NOT NULL AND p.qc_user_id IS NOT NULL))
                THEN 1 ELSE 0 END) AS complete_shipping,
       SUM(piece.legacy_fill) AS fill_count,COUNT(p.weight) AS weight_count
FROM merge_targets t LEFT JOIN production_product p ON p.production_record_id=t.card_id
LEFT JOIN merge_pieces piece ON piece.id=p.id
LEFT JOIN production_product_model m ON m.production_product_id=p.id GROUP BY t.card_id;
CREATE TEMPORARY TABLE merge_summary AS
SELECT card_id,COUNT(*) AS finished_count,COUNT(DISTINCT keep_id) AS distinct_parents,
       SUM(active_pieces) AS matched_count,MAX(model_count) AS max_models,SUM(model_count) AS planned_models,
       COUNT(NULLIF(TRIM(keep_number),'')) AS numbered_parents,COUNT(keep_qc_time) AS checked_parents,
       COUNT(keep_out_time) AS shipped_parents,
       COALESCE(SUM(keep_qc='pass' OR keep_status IN ('pass','pending_warehouse_in','warehoused','warehouse_out','completed')),0)
           AS passed,MAX(has_trace OR mixed_state) AS review_history,
       GROUP_CONCAT(DISTINCT IF(member_decision='READY',NULL,member_decision) ORDER BY member_decision) AS reasons
FROM merge_results GROUP BY card_id;
-- 既有历史明细不可改写。经整卡核实可以补齐遗漏明细，旧的归属、编号和原始重量继续保留。
CREATE TEMPORARY TABLE merge_map_checks AS
SELECT e.card_id,SUM(m.keep_id IS NULL OR e.design_product_id<>m.design_id OR e.sort_order<>m.sort_order
       OR NOT(e.file_name <=> BINARY m.file_name) OR NOT(e.legacy_product_id <=> m.old_id)
       OR NOT(e.legacy_product_no <=> BINARY m.product_no)) AS conflicts
FROM merge_existing e LEFT JOIN merge_members m ON m.card_id=e.card_id AND m.keep_id=e.production_product_id
 AND m.file_id=e.print_file_id GROUP BY e.card_id;
CREATE TEMPORARY TABLE merge_cards AS
SELECT t.*,a.active_count,s.finished_count,COALESCE(h.qualified_count,s.passed) AS new_passed,
       COALESCE(h.unqualified_count,t.unqualified_count) AS new_failed,
       CASE WHEN a.application_item=1 THEN 'PROCESSING_APPLICATION_ITEM'
            WHEN a.mapped>0 AND t.verified_manifest=0 THEN 'EXISTING_MODEL_MAP'
            WHEN z.conflicts>0 THEN 'EXISTING_MAP_CONFLICT_VERIFY_ARCHIVE'
            WHEN t.card_id=950 AND t.record_no='PR-000950' THEN 'VERIFY_HISTORICAL_MANIFEST'
            WHEN t.verified_manifest=0 AND t.deleted_design=1 AND t.use_archived_design=0 THEN 'VERIFY_HISTORICAL_MANIFEST'
            WHEN s.reasons IS NOT NULL THEN s.reasons
            WHEN s.card_id IS NULL OR s.distinct_parents<>s.finished_count OR s.matched_count<>a.active_count
               THEN 'VERIFY_HISTORICAL_MANIFEST'
            WHEN s.max_models<2 THEN 'NO_MERGED_PRODUCT'
            WHEN a.mapped=s.planned_models AND a.active_count=s.finished_count
                AND t.total_product_count=s.finished_count AND t.qualified_count=COALESCE(h.qualified_count,s.passed)
                AND t.unqualified_count=COALESCE(h.unqualified_count,t.unqualified_count) THEN 'EXISTING_MODEL_MAP'
            -- 旧补录按模型增加过合格数。逐件质检状态一致、首件有原凭据时，沿用该件编号并重算整卡。
            WHEN h.card_id IS NULL AND t.verified_manifest=0 AND a.deleted_count=0 AND a.all_at_passed_warehouse_stage=1
                 AND t.unqualified_count=0 AND t.total_product_count=a.active_count AND t.qualified_count=a.active_count
                 AND s.numbered_parents=s.finished_count AND s.checked_parents=s.finished_count
                 AND (t.card_status=6010 OR (s.shipped_parents=s.finished_count AND (
                     a.shipped_with_time=s.shipped_parents OR
                     -- 已复核的 A、B 两批允许模型分别出库。其他单据仍走原人工核验路径。
                     (a.complete_shipping=1 AND a.shipped_with_time=a.active_count AND (
                       (t.card_id IN (2880,2885,3016,3017,3019,3033,3037,3063,3064,3068,3105,3113,3117,3126,
                          3130,3141,3152,3173,3208,3218,3224,3226,3228,3230,3251,3263,3323,3329,3349)
                        AND a.fill_count=a.active_count-s.finished_count AND a.fill_count>0)
                       OR (t.card_id IN (3382,3433,3435,3465,3467,3470,3474,3528,3647,3718,3731,3733,3749,3755,
                          3757,3758,3761,3790,3829,3834,3875,3887,3889,3891,3895,3898,3912,3974,3984)
                        AND a.fill_count=0 AND a.weight_count=a.active_count)
                     )))))
               THEN 'READY'
            WHEN (t.verified_manifest=1 OR t.card_status NOT IN (2030,3010,3020,3030,4010)
                  OR s.review_history=1 OR t.qualified_count<>0 OR t.unqualified_count<>0
                  OR t.total_product_count<>a.active_count OR a.deleted_count>0) AND h.card_id IS NULL
               THEN 'CONFIRM_PARENT_STATE_AND_QC_COUNTS'
            WHEN COALESCE(h.qualified_count,s.passed)<>s.passed THEN 'CHECK_QC_COUNTS'
            ELSE 'READY' END AS decision
FROM merge_targets t JOIN merge_actual a ON a.card_id=t.card_id LEFT JOIN merge_map_checks z ON z.card_id=t.card_id
LEFT JOIN merge_summary s ON s.card_id=t.card_id LEFT JOIN merge_review_cards h ON h.card_id=t.card_id;

SELECT order_code,record_no,card_id,card_status,decision,total_product_count AS old_count,
       finished_count AS proposed_count,qualified_count AS old_qualified,new_passed AS proposed_qualified,
       unqualified_count AS old_unqualified,new_failed AS proposed_unqualified
FROM merge_cards ORDER BY card_id;
SELECT c.order_code,c.record_no,c.decision,m.card_id,m.design_id,m.keep_id,r.keep_number,r.keep_status,
       m.file_id,m.file_name,m.sort_order,m.old_id,m.product_no AS old_number,m.old_status,m.qc_result,
       m.udi_code,m.warehouse_in_time,m.warehouse_out_time,m.weight AS old_weight,r.weight_basis,r.total_weight
FROM merge_members m JOIN merge_cards c ON c.card_id=m.card_id
LEFT JOIN merge_results r ON r.card_id=m.card_id AND r.design_id=m.design_id AND r.keep_id=m.keep_id
ORDER BY m.card_id,m.design_id,m.keep_id,m.sort_order;
-- 另列当前设计无法对应的旧件，供按归档资料填写整卡清单。
SELECT c.record_no,p.production_record_id AS card_id,p.id AS unmatched_old_id,p.print_file_id,p.file_name,
       p.product_no,p.weight,p.status,p.qc_result,p.udi_code,p.warehouse_in_time,p.warehouse_out_time
FROM merge_pieces p JOIN merge_cards c ON c.card_id=p.production_record_id
LEFT JOIN merge_members m ON m.old_id=p.id WHERE m.old_id IS NULL AND c.decision<>'EXISTING_MODEL_MAP'
ORDER BY p.production_record_id,p.id;
SELECT c.record_no,e.production_product_id,e.design_product_id,e.print_file_id,e.file_name,e.sort_order,
       e.legacy_product_id,e.legacy_product_no,e.legacy_weight
FROM merge_existing e JOIN merge_cards c ON c.card_id=e.card_id ORDER BY e.card_id,e.production_product_id,e.sort_order;
-- 下列已删除/后来修改的设计记录仅供对照。以建卡时的归档文件为准填写 merge_verified_models。
SELECT c.record_no,c.card_id,d.id AS design_id,d.quantity,d.is_deleted AS design_deleted,
       f.package_file_id AS file_id,f.package_file_name AS file_name,f.sort_order,f.is_deleted AS link_deleted,
       d.update_time AS design_updated,f.update_time AS link_updated
FROM merge_cards c JOIN design_product d ON d.package_id=c.design_package_id AND d.order_id=c.order_id
 AND d.product_id=c.product_id LEFT JOIN design_product_file f ON f.design_product_id=d.id
WHERE c.deleted_design=1 OR c.decision LIKE '%VERIFY_HISTORICAL_MANIFEST%'
ORDER BY c.card_id,d.id,f.sort_order,f.id;
CREATE TEMPORARY TABLE merge_weight_changes AS
SELECT c.card_id,p.id AS keep_id,p.weight AS prior_weight,w.total_weight
FROM merge_verified_weights w JOIN production_product p ON p.id=w.keep_id AND p.is_deleted=0
JOIN merge_cards c ON c.card_id=p.production_record_id AND c.decision='EXISTING_MODEL_MAP'
JOIN merge_existing e ON e.production_product_id=p.id AND e.legacy_product_id=p.id
WHERE NOT (p.weight <=> w.total_weight);
SELECT card_id,keep_id,prior_weight,total_weight AS confirmed_weight FROM merge_weight_changes ORDER BY card_id,keep_id;

CREATE TEMPORARY TABLE merge_work AS
SELECT m.card_id,m.design_id,m.keep_id,m.file_id,m.file_name,m.sort_order,m.old_id,m.product_no,m.weight,
       m.pre_mapped,m.was_deleted
FROM merge_members m JOIN merge_cards c ON c.card_id=m.card_id AND c.decision='READY';
INSERT INTO production_product_model
    (production_product_id,design_product_id,print_file_id,file_name,sort_order,legacy_product_id,legacy_product_no,legacy_weight)
SELECT keep_id,design_id,file_id,file_name,sort_order,old_id,product_no,weight FROM merge_work
WHERE @merge_write=1 AND pre_mapped=0;

UPDATE production_product p JOIN merge_results s ON s.keep_id=p.id
JOIN merge_cards c ON c.card_id=s.card_id AND c.decision='READY'
SET p.weight=s.total_weight WHERE @merge_write=1 AND p.is_deleted=0 AND NOT(p.weight <=> s.total_weight);
UPDATE production_product p JOIN merge_work w ON w.old_id=p.id
SET p.is_deleted=1 WHERE @merge_write=1 AND w.old_id<>w.keep_id AND p.is_deleted=0;
UPDATE production_record r JOIN merge_cards c ON c.card_id=r.id
SET r.total_product_count=c.finished_count,r.qualified_count=c.new_passed,r.unqualified_count=c.new_failed,
    r.content_update_time=CURRENT_TIMESTAMP,r.flow_card_file_url=NULL,r.flow_card_generate_time=NULL
WHERE @merge_write=1 AND c.decision='READY';
UPDATE production_product p JOIN merge_weight_changes w ON w.keep_id=p.id
SET p.weight=w.total_weight WHERE @merge_write=1 AND p.is_deleted=0;
UPDATE production_record r JOIN merge_weight_changes w ON w.card_id=r.id
SET r.content_update_time=CURRENT_TIMESTAMP,r.flow_card_file_url=NULL,r.flow_card_generate_time=NULL
WHERE @merge_write=1;

-- 按执行前快照及写后实际状态计数，避免客户端在两条语句之间查询元数据而改变 ROW_COUNT()。
SELECT COUNT(IF(w.pre_mapped=0 AND m.production_product_id IS NOT NULL,1,NULL)),
       COUNT(IF(w.old_id<>w.keep_id AND w.was_deleted=0 AND p.is_deleted=1,1,NULL)),
       COUNT(IF(m.production_product_id IS NULL OR m.design_product_id<>w.design_id OR m.sort_order<>w.sort_order
          OR NOT(m.file_name <=> BINARY w.file_name) OR NOT(m.legacy_product_id <=> w.old_id)
          OR NOT(m.legacy_product_no <=> BINARY w.product_no) OR NOT(m.legacy_weight <=> w.weight)
          OR (w.old_id IS NOT NULL AND NOT(p.is_deleted <=> (w.old_id<>w.keep_id))),1,NULL))
INTO @mapped_rows,@retired_rows,@bad_members FROM merge_work w
LEFT JOIN production_product_model m ON m.production_product_id=w.keep_id AND m.print_file_id=w.file_id
LEFT JOIN production_product p ON p.id=w.old_id;
SELECT COUNT(*) INTO @bad_weights FROM merge_results s JOIN merge_cards c ON c.card_id=s.card_id
LEFT JOIN production_product p ON p.id=s.keep_id
WHERE c.decision='READY' AND (p.id IS NULL OR p.is_deleted<>0 OR NOT(p.weight <=> s.total_weight)
    OR NOT(p.product_no <=> BINARY s.keep_number) OR NOT(p.status <=> BINARY s.keep_status));
SELECT COUNT(*) INTO @bad_cards FROM merge_cards c LEFT JOIN production_record r ON r.id=c.card_id
WHERE c.decision='READY' AND (r.id IS NULL OR r.flow_card_file_url IS NOT NULL OR r.flow_card_generate_time IS NOT NULL
    OR r.total_product_count<>c.finished_count OR r.qualified_count<>c.new_passed
    OR r.unqualified_count<>c.new_failed OR (SELECT COUNT(*) FROM production_product p
      WHERE p.production_record_id=r.id AND p.is_deleted=0)<>c.finished_count);

SELECT COUNT(*),COUNT(IF(p.id IS NULL OR p.is_deleted<>0 OR NOT(p.weight <=> w.total_weight),1,NULL))
INTO @reweighed,@bad_reweighed FROM merge_weight_changes w LEFT JOIN production_product p ON p.id=w.keep_id;
SELECT COUNT(IF(decision='READY',1,NULL)),COUNT(IF(decision NOT IN ('READY','EXISTING_MODEL_MAP','NO_MERGED_PRODUCT'),1,NULL))
INTO @ready_cards,@awaiting_review FROM merge_cards;
SET @finish=IF(@merge_write=1 AND @bad_reweighed=0
               AND @bad_cards=0 AND @bad_members=0 AND @bad_weights=0,'COMMIT','ROLLBACK');
PREPARE finish_merge FROM @finish;
EXECUTE finish_merge;
DEALLOCATE PREPARE finish_merge;
SELECT CASE WHEN @merge_apply=0 THEN 'PREVIEW' WHEN @merge_bulk AND @has_manual_inputs THEN 'NO_WRITE_BULK_HAS_MANUAL_INPUTS'
            WHEN COALESCE(@merge_write,0)<>1 THEN 'NO_WRITE_CHECK_ORDER_AND_LOCK'
            WHEN @finish='ROLLBACK' THEN 'ROLLED_BACK_VERIFY_COUNTS'
            WHEN @ready_cards=0 AND @reweighed=0 THEN 'NO_ELIGIBLE_CHANGES'
            ELSE 'APPLIED' END AS result,
       IF(@finish='COMMIT',@mapped_rows,0) AS saved_models,IF(@finish='COMMIT',@retired_rows,0) AS retired_product_rows,
       IF(@finish='COMMIT',@reweighed,0) AS confirmed_weights,
       @awaiting_review AS cards_awaiting_review,@ready_cards AS ready_cards,
       IF(@finish='COMMIT',@ready_cards,0) AS repaired_cards;
DO IF(@merge_write=1,RELEASE_LOCK(@merge_lock),NULL);
DROP TEMPORARY TABLE merge_work,merge_weight_changes,merge_cards,merge_map_checks,merge_summary,merge_actual,
    merge_results,merge_sets,merge_manifest_checks,merge_design_checks,merge_members,merge_plan,merge_auto,merge_anchors,merge_existing,
    merge_pieces,merge_targets,merge_design,merge_scope;
DROP TEMPORARY TABLE IF EXISTS production_product_model;
SET @merge_apply=NULL, @merge_apply_all=NULL;
