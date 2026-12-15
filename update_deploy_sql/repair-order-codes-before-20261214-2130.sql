-- 医工宝 / MySQL 8.0.21+ / 人工专项修复。切点为北京时间，order_main.create_time 是业务 DATETIME。
-- 在专用连接选中业务库，使用 mysql --default-character-set=utf8mb4，禁止 --force。请勿在已有事务内运行。
-- 整份执行会直接提交业务变更。请先确认目标库、完成整库备份并停写（应用、任务、同步及恢复）。
-- SOURCE 本文件即自动校验、备份、更新并复核。最后返回 APPLIED 表示成功，ALREADY_APPLIED 表示已执行。
-- 验收前保持停写。需要撤销时执行 APPLIED 返回的 rollback_sql。恢复写入后禁止用此脚本盲目回退。
-- 预检和写入均可能扫描并锁定业务表。审计表含新旧编号和业务文件名，限制访问并保留。
-- 不重放全量 JOYE 重编，不改旧系统专区、归档字节、存储位置、消息原文、备份库。
SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS ygb_code_20261214_run (
    id TINYINT PRIMARY KEY,
    token CHAR(64) NOT NULL,
    before_hash CHAR(64) NOT NULL,
    after_hash CHAR(64) NOT NULL,
    plan_hash CHAR(64) NOT NULL,
    state ENUM('APPLIED','ROLLED_BACK') NOT NULL,
    applied_at DATETIME(6) NOT NULL,
    rolled_back_at DATETIME(6) NULL,
    applied_by VARCHAR(288) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS ygb_code_20261214_backup (
    field_name VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    row_key VARCHAR(64) NOT NULL,
    part_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    old_value TEXT NOT NULL,
    new_value TEXT NOT NULL,
    PRIMARY KEY (field_name,row_key,part_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

DROP PROCEDURE IF EXISTS ygb_cutover_20261214;
DELIMITER //
CREATE PROCEDURE ygb_cutover_20261214(IN p_mode VARCHAR(16), IN p_token VARCHAR(128))
SQL SECURITY INVOKER
main: BEGIN
    DECLARE cutoff DATETIME DEFAULT '2026-12-14 21:30:00';
    DECLARE lock_name VARCHAR(64);
    DECLARE locked INT DEFAULT 0;
    DECLARE in_tx BOOLEAN DEFAULT FALSE;
    DECLARE phase_no INT DEFAULT 0;
    DECLARE before_digest, expected_digest, observed_digest, plan_digest, ticket CHAR(64);
    DECLARE saved_state VARCHAR(16);
    DECLARE old_count, new_count, order_changes, fields_changed BIGINT;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        IF in_tx THEN ROLLBACK; END IF;
        IF locked=1 THEN DO RELEASE_LOCK(lock_name); END IF;
        RESIGNAL;
    END;

    IF p_mode IS NULL OR BINARY p_mode NOT IN ('PREVIEW','APPLY','ROLLBACK')
       OR @@autocommit<>1 OR @@session.sql_safe_updates<>0 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Use a dedicated autocommit connection; check mode and SQL_SAFE_UPDATES';
    END IF;
    IF NOT (FIND_IN_SET('STRICT_TRANS_TABLES',@@sql_mode) OR FIND_IN_SET('STRICT_ALL_TABLES',@@sql_mode)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Strict SQL mode required';
    END IF;
    SET lock_name=SHA2(CONCAT(DATABASE(),'/order-code-cutover-20261214'),256);
    SELECT GET_LOCK(lock_name,0) INTO locked;
    IF NOT (locked <=> 1) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Another order-code repair is running';
    END IF;

    IF (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()
        AND engine='InnoDB' AND table_name IN (
          'ygb_code_20261214_run','ygb_code_20261214_backup','order_main','design_package',
          'production_record','design_package_file','design_product','design_product_file',
          'design_processing_application','design_processing_application_item','production_product',
          'production_product_model','file_detail'))<>13
       OR NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
           AND table_name='order_main' AND column_name='create_time' AND data_type='datetime')
       OR NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
           AND table_name='order_main' AND column_name='public_order_code' AND character_maximum_length>=32)
       OR (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE()
           AND table_name='order_main' AND index_name='uk_order_main_public_code' AND non_unique=0
           AND REGEXP_REPLACE(LOWER(expression),'[[:space:]()`]+','') =
               'casewhenis_deleted=0orchar_lengthpublic_order_code=15thenpublic_order_codeelsenullend')<>1
       OR NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
           AND table_name='design_package' AND index_name='uk_design_package_code' AND non_unique=0)
       OR EXISTS (SELECT 1 FROM information_schema.triggers WHERE trigger_schema=DATABASE()
           AND event_object_table IN ('order_main','design_package','production_record','design_package_file',
           'design_product','design_product_file','design_processing_application','design_processing_application_item',
           'production_product','production_product_model','file_detail','ygb_code_20261214_run','ygb_code_20261214_backup')) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Review schema, engines, triggers and unique indexes (including upgrade 14)';
    END IF;

    DROP TEMPORARY TABLE IF EXISTS tmp_yc_orders,tmp_yc_files,tmp_yc_values,tmp_yc_plan;
    CREATE TEMPORARY TABLE tmp_yc_orders (
        order_id BIGINT PRIMARY KEY, joye VARCHAR(32) NOT NULL, real_no VARCHAR(32) NOT NULL,
        UNIQUE KEY(joye)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
    CREATE TEMPORARY TABLE tmp_yc_files (
        file_id VARCHAR(64) PRIMARY KEY, owner_id BIGINT, ambiguous BOOLEAN NOT NULL
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
    CREATE TEMPORARY TABLE tmp_yc_values (
        field_name VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
        row_key VARCHAR(64) NOT NULL, part_id BIGINT NOT NULL, order_id BIGINT,
        val TEXT, stamp VARCHAR(256), PRIMARY KEY(field_name,row_key,part_id), KEY(order_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
    CREATE TEMPORARY TABLE tmp_yc_plan LIKE ygb_code_20261214_backup;

    SET TRANSACTION ISOLATION LEVEL SERIALIZABLE;
    START TRANSACTION;
    SET in_tx=TRUE;
    SELECT MAX(state),MAX(token) INTO saved_state,ticket FROM ygb_code_20261214_run WHERE id=1;
    IF saved_state='ROLLED_BACK' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Already rolled back. Retain the audit records and review before another repair';
    END IF;
    IF p_mode='ROLLBACK' AND (saved_state IS NULL OR NOT (BINARY ticket <=> BINARY p_token)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Rollback requires the original APPLIED token';
    END IF;
    IF saved_state IS NULL AND EXISTS (SELECT 1 FROM ygb_code_20261214_backup) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unpaired backup exists; investigate before proceeding';
    END IF;

    -- 全表核对（含软删除）。只有存在本脚本提交记录时才接受已恢复的历史号。
    IF EXISTS (SELECT 1 FROM order_main WHERE create_time IS NULL OR is_deleted IS NULL
        OR order_code IS NULL OR public_order_code IS NULL
        OR NOT REGEXP_LIKE(order_code,'^[0-9]{14}$','c') OR CHAR_LENGTH(order_code)<>14
        OR ((create_time>=cutoff OR BINARY public_order_code<>BINARY order_code) AND
            (CHAR_LENGTH(public_order_code)<>15 OR NOT REGEXP_LIKE(public_order_code,
              '^JOYE[0-9]{2}(0[1-9]|1[0-2])[A-HJKMNP-Z][2-9]{6}$','c')))) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing time or unexpected order code; inspect order_main before applying';
    END IF;
    IF EXISTS (SELECT 1 FROM order_main WHERE CHAR_LENGTH(public_order_code)=15
        AND BINARY SUBSTRING(public_order_code,9,1)<>BINARY SUBSTRING('ABCDEFGHJKMNPQRSTUVWXYZ',
        1+MOD(CAST(CONCAT(SUBSTRING(public_order_code,5,4),RIGHT(public_order_code,6)) AS UNSIGNED),23),1)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Invalid JOYE checksum';
    END IF;
    SELECT COUNT(CASE WHEN create_time<cutoff THEN 1 END),COUNT(CASE WHEN create_time>=cutoff THEN 1 END)
      INTO old_count,new_count FROM order_main;
    IF old_count=0 THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='No pre-cutover orders; check selected database'; END IF;
    INSERT INTO tmp_yc_orders
    SELECT id,public_order_code,order_code FROM order_main
    WHERE create_time<cutoff AND BINARY public_order_code<>BINARY order_code;
    SET order_changes=(SELECT COUNT(*) FROM tmp_yc_orders);
    IF saved_state='APPLIED' AND p_mode<>'ROLLBACK' THEN
        IF order_changes<>0 THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Previously applied but order codes drifted'; END IF;
        COMMIT;
        SET in_tx=FALSE;
        DO RELEASE_LOCK(lock_name);
        SELECT 'ALREADY_APPLIED' AS result,ticket AS original_token;
        LEAVE main;
    END IF;
    IF p_mode<>'ROLLBACK' AND order_changes<>old_count THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Mixed or already converted history without this journal; review the partial migration';
    END IF;
    IF EXISTS (SELECT order_code FROM order_main WHERE create_time<cutoff AND is_deleted=0
               GROUP BY order_code HAVING COUNT(*)>1) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Duplicate active target order code';
    END IF;
    IF p_mode='ROLLBACK' THEN
        IF order_changes<>0 THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Order scope changed after apply'; END IF;
        INSERT INTO tmp_yc_orders SELECT order_id,old_value,new_value FROM ygb_code_20261214_backup
        WHERE field_name='order_main.public_order_code';
        SET order_changes=(SELECT COUNT(*) FROM tmp_yc_orders);
        INSERT INTO tmp_yc_plan SELECT field_name,row_key,part_id,order_id,old_value,new_value
        FROM ygb_code_20261214_backup;
    END IF;

    -- 只认本单真实号和该单现有 JOYE。包序号取字符串，含前导零，不依赖 package_seq。
    IF EXISTS (SELECT 1 FROM design_package p JOIN tmp_yc_orders m ON m.order_id=p.order_id
        WHERE NOT REGEXP_LIKE(p.package_code,'^[A-Z0-9]+-[0-9]{1,9}$','c')
           OR BINARY SUBSTRING_INDEX(p.package_code,'-',1) NOT IN (BINARY m.joye,BINARY m.real_no)
           OR BINARY p.order_code<>BINARY m.real_no) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected design package prefix, owner or sequence';
    END IF;
    IF EXISTS (SELECT 1 FROM design_package p JOIN order_main o ON o.id=p.order_id
        WHERE p.is_deleted=0 GROUP BY
          IF(o.create_time<cutoff,CONCAT(o.order_code COLLATE utf8mb4_bin,'-',SUBSTRING_INDEX(p.package_code,'-',-1)),
             p.package_code COLLATE utf8mb4_bin)
        HAVING COUNT(*)>1) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Active package code collision after cutover';
    END IF;
    IF EXISTS (SELECT 1 FROM production_record r JOIN tmp_yc_orders m ON m.order_id=r.order_id
        LEFT JOIN design_package p ON p.id=r.design_package_id
        WHERE p.id IS NULL OR p.order_id<>r.order_id
           OR NOT REGEXP_LIKE(r.design_package_code,'^[A-Z0-9]+-[0-9]{1,9}$','c')
           OR BINARY SUBSTRING_INDEX(r.design_package_code,'-',1) NOT IN (BINARY m.joye,BINARY m.real_no)
           OR BINARY SUBSTRING_INDEX(r.design_package_code,'-',-1)<>BINARY SUBSTRING_INDEX(p.package_code,'-',-1)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Production package missing, mismatched or owned by another order';
    END IF;
    IF EXISTS (SELECT 1 FROM design_processing_application a JOIN tmp_yc_orders m ON m.order_id=a.order_id
        LEFT JOIN design_package p ON p.id=a.package_id WHERE p.id IS NULL OR p.order_id<>a.order_id
        OR NOT COALESCE(JSON_TYPE(JSON_EXTRACT(a.header_snapshot,'$.orderCode'))='STRING'
            AND BINARY JSON_UNQUOTE(JSON_EXTRACT(a.header_snapshot,'$.orderCode')) IN (BINARY m.joye,BINARY m.real_no),0)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Review processing header orderCode or package owner';
    END IF;

    -- 同一文件可能跨订单共用。按业务外键聚合归属，不能仅凭文件名反查订单。
    INSERT INTO tmp_yc_files
    SELECT fid,MIN(oid),COUNT(DISTINCT oid)>1 OR COUNT(oid)<>COUNT(*)
    FROM (
        SELECT CONVERT(file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, order_id AS oid
        FROM order_file
        UNION ALL
        SELECT CONVERT(file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, order_id AS oid
        FROM design_package
        UNION ALL
        SELECT CONVERT(file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, order_id AS oid
        FROM design_model
        UNION ALL
        SELECT CONVERT(template_file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, order_id AS oid
        FROM design_drawing
        UNION ALL
        SELECT CONVERT(revised_file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, order_id AS oid
        FROM design_drawing
        UNION ALL
        SELECT CONVERT(qr_file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, order_id AS oid
        FROM design_drawing
        UNION ALL
        SELECT CONVERT(template_file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, order_id AS oid
        FROM design_instruction
        UNION ALL
        SELECT CONVERT(revised_file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, order_id AS oid
        FROM design_instruction
        UNION ALL
        SELECT CONVERT(f.file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, p.order_id AS oid
        FROM design_package_file f LEFT JOIN design_package p ON p.id=f.package_id
        UNION ALL
        SELECT CONVERT(s.file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, p.order_id AS oid
        FROM design_package_file_screenshot s LEFT JOIN design_package_file f ON f.id=s.package_file_id LEFT JOIN design_package p ON p.id=f.package_id
        UNION ALL
        SELECT CONVERT(d.file_id USING utf8mb4) COLLATE utf8mb4_bin AS fid, a.order_id AS oid
        FROM design_processing_application_document d LEFT JOIN design_processing_application a ON a.id=d.application_id
        UNION ALL
        SELECT CONVERT(id USING utf8mb4) COLLATE utf8mb4_bin AS fid, CASE WHEN object_id REGEXP '^[0-9]{1,19}$' THEN CAST(object_id AS UNSIGNED) END AS oid
        FROM file_detail WHERE object_type IN ('10.5','10.21')
        UNION ALL
        SELECT CONVERT(f.id USING utf8mb4) COLLATE utf8mb4_bin AS fid, r.order_id AS oid
        FROM production_record r JOIN file_detail f ON f.url=r.flow_card_file_url COLLATE utf8mb4_unicode_ci AND BINARY f.url=BINARY r.flow_card_file_url WHERE r.flow_card_file_url IS NOT NULL AND f.object_type='10.8'
    ) AS refs WHERE fid IS NOT NULL AND fid<>'' GROUP BY fid;
    IF EXISTS (SELECT 1 FROM file_detail f JOIN tmp_yc_files x ON x.file_id=f.id COLLATE utf8mb4_bin
        WHERE x.ambiguous AND REGEXP_LIKE(f.original_filename,'JOYE[0-9]{4}[A-Z][2-9]{6}','c')) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Shared or unresolved JOYE file owner; inspect references first';
    END IF;
    IF EXISTS (SELECT 1 FROM file_detail f LEFT JOIN tmp_yc_files x ON x.file_id=f.id COLLATE utf8mb4_bin
        JOIN tmp_yc_orders m ON m.joye=REGEXP_SUBSTR(f.original_filename,'JOYE[0-9]{4}[A-Z][2-9]{6}',1,1,'c') COLLATE utf8mb4_bin
        WHERE f.object_type IN ('10.1','10.2','10.3','10.4','10.5','10.6','10.7','10.8','10.18','10.19','10.20','10.21','10.22')
          AND x.owner_id IS NOT NULL AND x.owner_id<>m.order_id) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='JOYE file references a different order';
    END IF;

    -- 同一套查询读取执行前和执行后的字段。指纹覆盖精确主键、订单归属、值及更新时戳。
    -- 主表同时记录新单，关联字段按所属订单选择。file_path 是 ZIP 内部展示相对路径。
    verify_loop: LOOP
        DELETE FROM tmp_yc_values;

        INSERT INTO tmp_yc_values
        SELECT 'design_package.package_code',t.id,0,t.order_id,
               t.package_code,CONCAT_WS('/',t.update_time,t.is_deleted,t.package_seq,t.file_id)
        FROM design_package t
        JOIN tmp_yc_orders m ON m.order_id=t.order_id WHERE t.package_code IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'design_package.file_name',t.id,0,t.order_id,
               t.file_name,t.update_time
        FROM design_package t
        JOIN tmp_yc_orders m ON m.order_id=t.order_id WHERE t.file_name IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'production_record.design_package_code',t.id,0,t.order_id,
               t.design_package_code,CONCAT_WS('/',t.update_time,t.is_deleted,t.design_package_id)
        FROM production_record t
        JOIN tmp_yc_orders m ON m.order_id=t.order_id WHERE t.design_package_code IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'production_record.product_name',t.id,0,t.order_id,
               t.product_name,t.update_time
        FROM production_record t
        JOIN tmp_yc_orders m ON m.order_id=t.order_id WHERE t.product_name IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'design_package_file.file_name',t.id,0,p.order_id,
               t.file_name,t.update_time
        FROM design_package_file t
        JOIN design_package p ON p.id=t.package_id
        JOIN tmp_yc_orders m ON m.order_id=p.order_id WHERE t.file_name IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'design_package_file.file_path',t.id,0,p.order_id,
               t.file_path,t.update_time
        FROM design_package_file t
        JOIN design_package p ON p.id=t.package_id
        JOIN tmp_yc_orders m ON m.order_id=p.order_id WHERE t.file_path IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'design_product.product_name',t.id,0,t.order_id,
               t.product_name,t.update_time
        FROM design_product t
        JOIN tmp_yc_orders m ON m.order_id=t.order_id WHERE t.product_name IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'design_product_file.package_file_name',t.id,0,p.order_id,
               t.package_file_name,t.update_time
        FROM design_product_file t
        JOIN design_product p ON p.id=t.design_product_id
        JOIN tmp_yc_orders m ON m.order_id=p.order_id WHERE t.package_file_name IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'design_processing_application.header_snapshot',t.id,0,t.order_id,
               JSON_UNQUOTE(JSON_EXTRACT(t.header_snapshot,'$.orderCode')),CONCAT_WS('/',t.update_time,t.package_id,t.revision,SHA2(JSON_REMOVE(t.header_snapshot,'$.orderCode'),256))
        FROM design_processing_application t
        JOIN tmp_yc_orders m ON m.order_id=t.order_id WHERE t.header_snapshot IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'design_processing_application_item.file_name',t.id,0,p.order_id,
               t.file_name,t.update_time
        FROM design_processing_application_item t
        JOIN design_processing_application p ON p.id=t.application_id
        JOIN tmp_yc_orders m ON m.order_id=p.order_id WHERE t.file_name IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'design_processing_application_item.product_name',t.id,0,p.order_id,
               t.product_name,t.update_time
        FROM design_processing_application_item t
        JOIN design_processing_application p ON p.id=t.application_id
        JOIN tmp_yc_orders m ON m.order_id=p.order_id WHERE t.product_name IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'production_product.file_name',t.id,0,r.order_id,
               t.file_name,t.update_time
        FROM production_product t
        JOIN production_record r ON r.id=t.production_record_id
        JOIN tmp_yc_orders m ON m.order_id=r.order_id WHERE t.file_name IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'production_product.product_name',t.id,0,r.order_id,
               t.product_name,t.update_time
        FROM production_product t
        JOIN production_record r ON r.id=t.production_record_id
        JOIN tmp_yc_orders m ON m.order_id=r.order_id WHERE t.product_name IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'production_product_model.file_name',t.production_product_id,t.print_file_id,r.order_id,
               t.file_name,t.design_product_id
        FROM production_product_model t
        JOIN production_product p ON p.id=t.production_product_id JOIN production_record r ON r.id=p.production_record_id
        JOIN tmp_yc_orders m ON m.order_id=r.order_id WHERE t.file_name IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'file_detail.original_filename',t.id,0,x.owner_id,
               t.original_filename,CONCAT_WS('/',t.update_time,SHA2(t.url,256))
        FROM file_detail t
        JOIN tmp_yc_files x ON x.file_id=t.id COLLATE utf8mb4_bin AND x.ambiguous=0
        JOIN tmp_yc_orders m ON m.order_id=x.owner_id WHERE t.original_filename IS NOT NULL;
        INSERT INTO tmp_yc_values
        SELECT 'order_main.public_order_code',t.id,0,t.id,
               t.public_order_code,CONCAT_WS('/',t.order_code,t.create_time,t.update_time,t.is_deleted,t.version)
        FROM order_main t;

        SELECT SHA2(CONCAT(COUNT(*),'/',HEX(BIT_XOR(UNHEX(SHA2(
                   JSON_ARRAY(field_name,row_key,part_id,order_id,val,stamp),256))))),256)
          INTO observed_digest FROM tmp_yc_values;
        IF observed_digest IS NULL THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unable to hash inventory'; END IF;
        IF phase_no=1 THEN
            IF observed_digest<>expected_digest THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Post-write inventory differs from expected values; transaction rolled back';
            END IF;
            LEAVE verify_loop;
        END IF;
        SET before_digest=observed_digest;

        IF p_mode<>'ROLLBACK' THEN
            IF EXISTS (SELECT 1 FROM tmp_yc_values v JOIN tmp_yc_orders m ON m.order_id=v.order_id
                WHERE REGEXP_LIKE(REPLACE(v.val,m.joye,''),'JOYE[0-9]{4}[A-Z][2-9]{6}','c')) THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='A related field contains a different JOYE number; review ownership';
            END IF;
            IF EXISTS (SELECT 1 FROM tmp_yc_values v JOIN tmp_yc_orders m ON m.order_id=v.order_id
                WHERE v.field_name='design_package_file.file_path' AND LOCATE(m.joye,v.val)>0
                  AND (INSTR(v.val,':')>0 OR LEFT(v.val,1) IN ('/',CHAR(92)))) THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Non-relative model path; inspect storage references';
            END IF;
            -- 区分大小写，禁止把较长编号中的片段或另一个订单的编号当作本单编号。
            IF EXISTS (SELECT 1 FROM tmp_yc_values v JOIN tmp_yc_orders m ON m.order_id=v.order_id
                WHERE LOCATE(m.joye,v.val)>0 AND REGEXP_LIKE(v.val,CONCAT('[A-Za-z0-9]',m.joye,'|',m.joye,'[A-Za-z0-9]'),'c')) THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Ambiguous embedded JOYE token; review file or product names';
            END IF;
            INSERT INTO tmp_yc_plan
            SELECT v.field_name,v.row_key,v.part_id,v.order_id,v.val,REPLACE(v.val,m.joye,m.real_no)
              FROM tmp_yc_values v JOIN tmp_yc_orders m ON m.order_id=v.order_id
             WHERE LOCATE(m.joye,v.val)>0;
        END IF;
        SELECT COUNT(*),SHA2(CONCAT(COUNT(*),'/',HEX(BIT_XOR(UNHEX(SHA2(
                   JSON_ARRAY(field_name,row_key,part_id,order_id,old_value,new_value),256))))),256)
          INTO fields_changed,plan_digest FROM tmp_yc_plan;
        IF plan_digest IS NULL OR (SELECT COUNT(*) FROM tmp_yc_plan WHERE field_name='order_main.public_order_code')<>old_count THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Incomplete order plan or backup';
        END IF;
        IF p_mode='ROLLBACK' THEN
            IF NOT EXISTS (SELECT 1 FROM ygb_code_20261214_run WHERE id=1 AND after_hash=before_digest AND plan_hash=plan_digest) THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Data or backup changed after commit; automatic rollback refused';
            END IF;
            -- 从不可变备份逆向构造回滚清单。
            DELETE FROM tmp_yc_plan;
            INSERT INTO tmp_yc_plan SELECT field_name,row_key,part_id,order_id,new_value,old_value
              FROM ygb_code_20261214_backup;
        ELSE
            SET ticket=SHA2(CONCAT_WS('/',@@server_uuid,DATABASE(),cutoff,before_digest,plan_digest),256);
            -- 直接执行时使用本事务刚生成的计划。显式传入预检令牌时仍校验计划是否过期。
            IF p_mode='APPLY' AND p_token IS NOT NULL AND NOT (BINARY ticket <=> BINARY p_token) THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Invalid or stale preview token; rerun PREVIEW on the target instance';
            END IF;
        END IF;

        SELECT DATABASE() AS db_name,@@server_uuid AS instance_uuid,cutoff AS beijing_cutoff,
               old_count AS orders_before_including_deleted,new_count AS orders_from_cutoff,
               SUM(is_deleted=1 AND create_time<cutoff) AS deleted_before,
               MAX(IF(create_time<cutoff,create_time,NULL)) AS last_before,
               MIN(IF(create_time>=cutoff,create_time,NULL)) AS first_from_cutoff
          FROM order_main;
        SELECT field_name,COUNT(*) AS changes FROM tmp_yc_plan GROUP BY field_name ORDER BY field_name;
        SELECT COUNT(*) AS unlinked_joye_file_names_skipped
          FROM file_detail f LEFT JOIN tmp_yc_files x ON x.file_id=f.id COLLATE utf8mb4_bin
         WHERE x.owner_id IS NULL AND REGEXP_LIKE(f.original_filename,'JOYE[0-9]{4}[A-Z][2-9]{6}','c');
        IF p_mode IN ('PREVIEW','APPLY') THEN
            -- 消息卡的订单号由服务端读取主单时投影。检查其他文本，保留历史原文供追溯。
            SELECT COUNT(*) AS messages_with_previous_code,
                   COALESCE(SUM(LOCATE(BINARY m.joye,BINARY n.title)>0),0) AS review_titles,
                   COALESCE(SUM(LOCATE(BINARY m.joye,BINARY JSON_UNQUOTE(
                       JSON_EXTRACT(IF(JSON_VALID(n.content),n.content,'{}'),'$.remark')))>0),0) AS review_remarks
            FROM notification_message n
            LEFT JOIN order_modification_apply a ON n.biz_type='MODIFY_APPLY' AND a.id=n.biz_id
            LEFT JOIN order_cancel_apply c ON n.biz_type='CANCEL_APPLY' AND c.id=n.biz_id
            LEFT JOIN production_record r ON n.biz_type='PRODUCTION_CARD' AND r.id=n.biz_id
            JOIN tmp_yc_orders m ON m.order_id=CASE WHEN n.biz_type='ORDER' THEN n.biz_id
                                               ELSE COALESCE(a.order_id,c.order_id,r.order_id) END
            WHERE LOCATE(BINARY m.joye,BINARY n.title)>0 OR LOCATE(BINARY m.joye,BINARY n.content)>0
               OR LOCATE(BINARY m.joye,BINARY CAST(n.biz_data AS CHAR CHARACTER SET utf8mb4))>0;
        END IF;
        IF p_mode='PREVIEW' THEN
            ROLLBACK;
            SET in_tx=FALSE;
            DO RELEASE_LOCK(lock_name);
            SELECT 'PREVIEW' AS result,ticket AS token,fields_changed AS field_changes,
                   CONCAT('CALL ygb_cutover_20261214(''APPLY'',''',ticket,''');') AS apply_sql;
            LEAVE main;
        END IF;

        -- 在临时清单先计算目标指纹。写后重新查询，核对实际值、归属和原更新时间。
        UPDATE tmp_yc_values v JOIN tmp_yc_plan d USING(field_name,row_key,part_id,order_id)
           SET v.val=d.new_value WHERE BINARY v.val=BINARY d.old_value;
        IF ROW_COUNT()<>fields_changed THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Source values or ownership changed'; END IF;
        SELECT SHA2(CONCAT(COUNT(*),'/',HEX(BIT_XOR(UNHEX(SHA2(
                   JSON_ARRAY(field_name,row_key,part_id,order_id,val,stamp),256))))),256)
          INTO expected_digest FROM tmp_yc_values;
        IF expected_digest IS NULL OR (p_mode='ROLLBACK' AND NOT EXISTS (
            SELECT 1 FROM ygb_code_20261214_run WHERE id=1 AND before_hash=expected_digest)) THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Expected digest missing or inconsistent with original state';
        END IF;

        IF p_mode='APPLY' THEN
            INSERT INTO ygb_code_20261214_backup(field_name,row_key,part_id,order_id,old_value,new_value)
            SELECT field_name,row_key,part_id,order_id,old_value,new_value FROM tmp_yc_plan;
            IF ROW_COUNT()<>fields_changed THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Incomplete backup'; END IF;
        END IF;

        UPDATE design_package t JOIN tmp_yc_plan d
          ON d.field_name='design_package.package_code' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.package_code=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.package_code=BINARY d.old_value;
        UPDATE design_package t JOIN tmp_yc_plan d
          ON d.field_name='design_package.file_name' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.file_name=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.file_name=BINARY d.old_value;
        UPDATE production_record t JOIN tmp_yc_plan d
          ON d.field_name='production_record.design_package_code' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.design_package_code=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.design_package_code=BINARY d.old_value;
        UPDATE production_record t JOIN tmp_yc_plan d
          ON d.field_name='production_record.product_name' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.product_name=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.product_name=BINARY d.old_value;
        UPDATE design_package_file t JOIN tmp_yc_plan d
          ON d.field_name='design_package_file.file_name' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.file_name=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.file_name=BINARY d.old_value;
        UPDATE design_package_file t JOIN tmp_yc_plan d
          ON d.field_name='design_package_file.file_path' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.file_path=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.file_path=BINARY d.old_value;
        UPDATE design_product t JOIN tmp_yc_plan d
          ON d.field_name='design_product.product_name' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.product_name=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.product_name=BINARY d.old_value;
        UPDATE design_product_file t JOIN tmp_yc_plan d
          ON d.field_name='design_product_file.package_file_name' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.package_file_name=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.package_file_name=BINARY d.old_value;
        UPDATE design_processing_application t JOIN tmp_yc_plan d
          ON d.field_name='design_processing_application.header_snapshot' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.header_snapshot=JSON_SET(t.header_snapshot,'$.orderCode',d.new_value),t.update_time=t.update_time
        WHERE BINARY JSON_UNQUOTE(JSON_EXTRACT(t.header_snapshot,'$.orderCode'))=BINARY d.old_value;
        UPDATE design_processing_application_item t JOIN tmp_yc_plan d
          ON d.field_name='design_processing_application_item.file_name' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.file_name=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.file_name=BINARY d.old_value;
        UPDATE design_processing_application_item t JOIN tmp_yc_plan d
          ON d.field_name='design_processing_application_item.product_name' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.product_name=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.product_name=BINARY d.old_value;
        UPDATE production_product t JOIN tmp_yc_plan d
          ON d.field_name='production_product.file_name' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.file_name=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.file_name=BINARY d.old_value;
        UPDATE production_product t JOIN tmp_yc_plan d
          ON d.field_name='production_product.product_name' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.product_name=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.product_name=BINARY d.old_value;
        UPDATE production_product_model t JOIN tmp_yc_plan d
          ON d.field_name='production_product_model.file_name' AND t.production_product_id=CAST(d.row_key AS UNSIGNED) AND t.print_file_id=d.part_id
        SET t.file_name=d.new_value
        WHERE BINARY t.file_name=BINARY d.old_value;
        UPDATE file_detail t JOIN tmp_yc_plan d
          ON d.field_name='file_detail.original_filename' AND t.id=d.row_key COLLATE utf8mb4_unicode_ci
             AND BINARY t.id=BINARY d.row_key
        SET t.original_filename=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.original_filename=BINARY d.old_value;
        UPDATE order_main t JOIN tmp_yc_plan d
          ON d.field_name='order_main.public_order_code' AND t.id=CAST(d.row_key AS UNSIGNED)
        SET t.public_order_code=d.new_value,t.update_time=t.update_time
        WHERE BINARY t.public_order_code=BINARY d.old_value;

        SET phase_no=1;
    END LOOP;

    IF p_mode='APPLY' THEN
        INSERT INTO ygb_code_20261214_run(id,token,before_hash,after_hash,plan_hash,state,applied_at,applied_by)
        VALUES(1,ticket,before_digest,observed_digest,plan_digest,'APPLIED',UTC_TIMESTAMP(6),USER());
    ELSE
        UPDATE ygb_code_20261214_run SET state='ROLLED_BACK',rolled_back_at=UTC_TIMESTAMP(6)
        WHERE id=1 AND state='APPLIED';
        IF ROW_COUNT()<>1 THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing repair receipt'; END IF;
    END IF;
    COMMIT;
    SET in_tx=FALSE;
    DO RELEASE_LOCK(lock_name);
    SELECT IF(p_mode='APPLY','APPLIED','ROLLED_BACK') AS result,ticket AS token,
           order_changes AS orders_changed,fields_changed AS field_changes,
           IF(p_mode='APPLY',CONCAT('CALL ygb_cutover_20261214(''ROLLBACK'',''',ticket,''');'),NULL) AS rollback_sql;
END//
DELIMITER ;

CALL ygb_cutover_20261214('APPLY',NULL);
