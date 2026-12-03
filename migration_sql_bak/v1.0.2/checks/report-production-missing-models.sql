-- MySQL 8.0，只读。连接医工宝业务库后执行整条查询，将结果网格导出为 Excel。
-- 找到受影响工单后展开该工单的全部打印模型。客户确认列留空，供客户抽样填写。
-- 已补录范围以实际执行批次为准。下方预填本地已核对的一批，换库时修改或移除。
-- 如需加入多个批次，用 UNION ALL 追加各批次的时间和产品 ID 范围。
-- 未登记的历史补录批次不计入“本批已补录件数”。缺失模型仍会按现有明细核对。
WITH repair_batches AS (
    SELECT CAST('2026-11-16 15:07:23' AS DATETIME) AS created_from,
           CAST('2026-11-16 15:07:24' AS DATETIME) AS created_before,
           5076 AS first_product_id, 5642 AS last_product_id
),
design_models AS (
    SELECT pr.id AS record_id, o.public_order_code AS order_code, pr.record_no,
           CONCAT(o.public_order_code, '-', CASE
               WHEN (SUBSTRING_INDEX(pkg.package_code, '-', -1) REGEXP '^[0-9]{1,9}$'
                     AND pkg.package_code IN (CONCAT(o.order_code, '-', SUBSTRING_INDEX(pkg.package_code, '-', -1)),
                                              CONCAT(o.public_order_code, '-', SUBSTRING_INDEX(pkg.package_code, '-', -1))))
               THEN SUBSTRING_INDEX(pkg.package_code, '-', -1)
               ELSE CAST(pkg.package_seq AS CHAR) END) AS design_package_code,
           dp.id AS design_row_id, dp.product_name, dp.spec_name,
           CASE WHEN dp.quantity > 0 THEN dp.quantity ELSE 1 END AS expected_pieces,
           pf.package_file_id AS file_id, REPLACE(pf.package_file_name, o.order_code, COALESCE(o.public_order_code, '')) AS file_name,
           ROW_NUMBER() OVER (PARTITION BY pr.id, dp.id ORDER BY pf.sort_order, pf.id) AS file_rank,
           COUNT(*) OVER (PARTITION BY pr.id, pf.package_file_id) AS file_references,
           (dp.create_time > pr.create_time OR pf.create_time > pr.create_time) AS source_changed
    FROM production_record pr
    JOIN order_main o ON o.id = pr.order_id
    JOIN design_package pkg ON pkg.id = pr.design_package_id AND pkg.is_deleted = 0
    JOIN design_product dp ON dp.package_id = pkg.id AND dp.product_id = pr.product_id AND dp.is_deleted = 0
    LEFT JOIN design_product_file pf ON pf.design_product_id = dp.id AND pf.is_deleted = 0
    WHERE pr.is_deleted = 0
),
product_evidence AS (
    SELECT pp.production_record_id AS record_id, pp.print_file_id AS file_id, pp.id, pp.product_no,
           pp.is_deleted,
           EXISTS (
               SELECT 1 FROM repair_batches b
               WHERE pp.id BETWEEN b.first_product_id AND b.last_product_id
                 AND pp.create_time >= b.created_from AND pp.create_time < b.created_before
           ) AS from_backfill
    FROM production_product pp
),
per_model AS (
    SELECT p.record_id, p.file_id,
           SUM(p.is_deleted = 0) AS active_pieces,
           SUM(p.is_deleted = 0 AND p.from_backfill = 1) AS repaired_pieces,
           SUM(p.is_deleted = 1) AS deleted_pieces,
           SUM(p.is_deleted = 0 AND p.from_backfill = 1 AND NULLIF(TRIM(p.product_no), '') IS NOT NULL)
               AS repaired_numbered_pieces,
           MIN(CASE WHEN p.is_deleted = 0 AND p.from_backfill = 0
                    THEN NULLIF(TRIM(p.product_no), '') END) AS original_product_no,
           MIN(CASE WHEN p.is_deleted = 0 AND p.from_backfill = 1
                    THEN NULLIF(TRIM(p.product_no), '') END) AS example_product_no
    FROM product_evidence p
    GROUP BY p.record_id, p.file_id
),
per_record AS (
    SELECT production_record_id AS record_id, COUNT(*) AS active_pieces
    FROM production_product
    WHERE is_deleted = 0
    GROUP BY production_record_id
),
model_check AS (
    SELECT m.*, COALESCE(p.active_pieces, 0) AS active_pieces,
           COALESCE(p.repaired_pieces, 0) AS repaired_pieces,
           COALESCE(p.deleted_pieces, 0) AS deleted_pieces,
           COALESCE(p.repaired_numbered_pieces, 0) AS repaired_numbered_pieces,
           p.original_product_no, p.example_product_no
    FROM design_models m
    LEFT JOIN per_model p ON p.record_id = m.record_id AND p.file_id = m.file_id
),
record_check AS (
    SELECT m.*,
           MAX(m.source_changed = 1 OR m.file_id IS NULL OR m.file_references <> 1)
               OVER (PARTITION BY m.record_id) AS ambiguous_design,
           MAX((m.file_rank = 1 AND m.active_pieces - m.repaired_pieces <> m.expected_pieces)
               OR m.active_pieces > m.expected_pieces
               OR (m.active_pieces < m.expected_pieces AND m.deleted_pieces > 0))
               OVER (PARTITION BY m.record_id) AS ambiguous_details,
           SUM(m.active_pieces) OVER (PARTITION BY m.record_id) AS matched_pieces,
           MAX(m.file_rank > 1 AND m.file_id IS NOT NULL
               AND (m.repaired_pieces > 0 OR m.active_pieces < m.expected_pieces))
               OVER (PARTITION BY m.record_id) AS affected_record
    FROM model_check m
),
report AS (
    SELECT m.*, GREATEST(m.expected_pieces - m.active_pieces, 0) AS missing_pieces,
           CASE
               WHEN m.repaired_pieces = 0 AND m.active_pieces = m.expected_pieces THEN '原有明细'
               WHEN m.ambiguous_design = 1 THEN '待核对：设计来源有变更或关联不唯一'
               WHEN m.ambiguous_details = 1 OR m.matched_pieces <> COALESCE(p.active_pieces, 0)
                   THEN '待核对：现有明细与旧版建单特征不一致'
               WHEN m.active_pieces < m.expected_pieces AND m.repaired_pieces > 0 THEN '部分补齐'
               WHEN m.active_pieces < m.expected_pieces THEN '仍缺失'
               ELSE '已补齐'
           END AS audit_result
    FROM record_check m
    LEFT JOIN per_record p ON p.record_id = m.record_id
    WHERE m.affected_record = 1 AND m.file_id IS NOT NULL
)
SELECT ROW_NUMBER() OVER (ORDER BY record_no, design_row_id, file_rank, file_id) AS `序号`,
       order_code AS `订单编号`,
       record_no AS `生产工单编号`,
       design_package_code AS `数据包编号`,
       product_name AS `产品名称`,
       spec_name AS `规格型号`,
       file_name AS `打印模型文件名`,
       expected_pieces AS `设计应有件数`,
       active_pieces AS `当前明细件数`,
       active_pieces - repaired_pieces AS `非本批补录件数`,
       repaired_pieces AS `本批已补录件数`,
       missing_pieces AS `当前仍缺件数`,
       repaired_numbered_pieces AS `补录件已有编号数`,
       COALESCE(original_product_no, '') AS `原有产品编号示例`,
       COALESCE(example_product_no, '') AS `补录产品编号示例`,
       audit_result AS `系统核对结果`,
       '' AS `客户抽样确认`,
       '' AS `客户备注`
FROM report
ORDER BY record_no, design_row_id, file_rank, file_id;
