-- 迁移后只读核对。每行对应一个包的一张生产卡；缺包、缺申请、缺卡仍会展示。
-- 在制/已出库单保留历史来源。2030 无卡须核实线下实物交付，禁止自动重放完成事件。
WITH cards AS (
    SELECT order_id, COUNT(*) AS card_count
    FROM production_record WHERE is_deleted=0 GROUP BY order_id
),
pieces AS (
    SELECT production_record_id, COUNT(*) AS piece_count, SUM(status='in_process') AS in_process
    FROM production_product WHERE is_deleted=0 GROUP BY production_record_id
),
old_docs AS (
    SELECT package_id FROM design_product WHERE is_deleted=0
    UNION SELECT package_id FROM design_instruction WHERE is_deleted=0
    UNION SELECT package_id FROM design_drawing WHERE is_deleted=0
)
SELECT o.id AS order_id, o.public_order_code, o.status AS order_status, p.id AS package_id, p.batch_id,
       a.id AS application_id, a.status AS application_status, a.archived_document_id,
       r.id AS record_id, r.processing_application_id AS card_source, r.status AS card_status,
       COALESCE(x.piece_count,0) AS piece_count, COALESCE(x.in_process,0) AS in_process_count,
       CASE WHEN o.status IN (6030,8010) THEN '已出库或完成：保留历史文件'
            WHEN o.status=2030 AND COALESCE(c.card_count,0)=0 THEN '设计完成无卡：核实线下交付'
            WHEN r.status=3030 AND r.processing_application_id IS NULL AND r.print_finish_time IS NOT NULL
              AND EXISTS (SELECT 1 FROM production_process pp WHERE pp.production_record_id=r.id
                          AND pp.is_deleted=0 AND LOWER(pp.process_type)='print' AND UPPER(pp.status)='COMPLETED')
                 THEN '旧卡打印结束：核实生产件后逐卡补转'
            WHEN r.processing_application_id IS NULL AND r.id IS NOT NULL THEN '历史在制：沿用旧卡与文档'
            WHEN o.status=2020 AND old.package_id IS NOT NULL AND a.id IS NULL THEN '设计中有旧资料：设计师核对预填草稿'
            WHEN a.id IS NOT NULL THEN '已使用加工申请'
            ELSE '尚无加工申请' END AS review_reason
FROM order_main o
LEFT JOIN cards c ON c.order_id=o.id
LEFT JOIN design_package p ON p.order_id=o.id AND p.is_deleted=0
LEFT JOIN old_docs old ON old.package_id=p.id
LEFT JOIN design_processing_application a ON a.package_id=p.id AND a.order_id=o.id AND a.is_deleted=0
LEFT JOIN production_record r ON r.design_package_id=p.id AND r.order_id=o.id AND r.is_deleted=0
LEFT JOIN pieces x ON x.production_record_id=r.id
WHERE o.order_type=2 AND COALESCE(o.needs_physical_delivery,1)=1 AND o.is_deleted=0
ORDER BY o.id,p.id,r.id;
