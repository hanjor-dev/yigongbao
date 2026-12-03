-- 迁移后只读核对。每行对应一个包的一张生产卡；缺包、缺申请、缺卡仍会展示。
-- 在制/已出库单保留历史来源。2030 无卡须核实线下实物交付，禁止自动重放完成事件。
WITH cards AS (
    SELECT order_id, COUNT(*) AS card_count
    FROM production_record WHERE is_deleted=0 GROUP BY order_id
), package_cards AS (
    SELECT order_id,design_package_id,
           MAX(CASE WHEN order_type=1 THEN 1 ELSE 0 END) AS medical,
           MAX(CASE WHEN order_type=2 OR processing_application_id IS NOT NULL THEN 1 ELSE 0 END) AS processing
    FROM production_record WHERE is_deleted=0 GROUP BY order_id,design_package_id
),
pieces AS (
    SELECT production_record_id, COUNT(*) AS piece_count,
           SUM(CASE WHEN status COLLATE utf8mb4_bin='in_process' THEN 1 ELSE 0 END) AS in_process,
           COUNT(*) - SUM(CASE WHEN status COLLATE utf8mb4_bin='cancelled' THEN 1 ELSE 0 END) AS active_count
    FROM production_product WHERE is_deleted=0 GROUP BY production_record_id
),
finished_print AS (
    SELECT production_record_id
    FROM production_process
    WHERE is_deleted=0 AND process_type='print'
    GROUP BY production_record_id
    HAVING COUNT(*)=1 AND MAX(CASE WHEN status COLLATE utf8mb4_bin='completed' THEN end_time END) IS NOT NULL
),
old_docs AS (
    SELECT order_id,package_id FROM design_product WHERE is_deleted=0
    UNION SELECT order_id,package_id FROM design_instruction WHERE is_deleted=0
    UNION SELECT order_id,package_id FROM design_drawing WHERE is_deleted=0
)
SELECT o.id AS order_id, o.public_order_code, o.status AS order_status, p.id AS package_id, p.batch_id,
       o.order_type, CASE WHEN k.medical=1 AND (k.processing=1 OR a.id IS NOT NULL) THEN '关联冲突'
            WHEN k.processing=1 THEN '非医疗器械'
            WHEN k.medical=1 THEN '医疗器械'
            WHEN a.id IS NOT NULL AND a.status='ARCHIVED' THEN '非医疗器械'
            WHEN a.id IS NOT NULL AND old.package_id IS NOT NULL THEN '关联冲突'
            WHEN a.id IS NOT NULL THEN '非医疗器械'
            WHEN old.package_id IS NOT NULL THEN '医疗器械'
            ELSE '未关联' END AS package_business_branch,
       a.id AS application_id, a.status AS application_status, a.archived_document_id,
       r.id AS record_id, r.processing_application_id AS card_source, r.status AS card_status,
       COALESCE(x.piece_count,0) AS piece_count, COALESCE(x.in_process,0) AS in_process_count,
       CASE WHEN (k.medical=1 AND (k.processing=1 OR a.id IS NOT NULL))
              OR (k.medical IS NULL AND k.processing IS NULL AND a.status='DRAFT' AND old.package_id IS NOT NULL)
                 THEN '业务关联冲突：需核对现有资料'
            WHEN o.status IN (6030,8010) THEN '已出库或完成：保留历史文件'
            WHEN o.status=2030 AND r.id IS NULL AND (p.id IS NOT NULL OR COALESCE(c.card_count,0)=0)
                 THEN '设计完成无卡：核实线下交付'
            WHEN r.order_type=2 AND r.status=3030 AND r.processing_application_id IS NULL AND f.production_record_id IS NOT NULL
                 THEN CASE WHEN r.processing_center_id IS NULL THEN '旧卡打印结束：需人工核实认领中心'
                           WHEN x.active_count>0 AND x.active_count=x.in_process
                           THEN '旧卡打印结束：可逐卡补转质检'
                           ELSE '旧卡打印结束：需人工核实生产件状态' END
            WHEN r.processing_application_id IS NULL AND r.id IS NOT NULL THEN '历史在制：沿用旧卡与文档'
            WHEN a.id IS NOT NULL THEN '已使用加工申请'
            ELSE '尚无加工申请' END AS review_reason
FROM order_main o
LEFT JOIN cards c ON c.order_id=o.id
LEFT JOIN design_package p ON p.order_id=o.id AND p.is_deleted=0
    AND (p.batch_id IS NULL OR EXISTS (
        SELECT 1 FROM design_package_batch b
        WHERE b.id=p.batch_id AND b.order_id=o.id AND b.is_deleted=0 AND b.status<>'CANCELLED'
    ))
LEFT JOIN package_cards k ON k.order_id=o.id AND k.design_package_id=p.id
LEFT JOIN old_docs old ON old.package_id=p.id AND old.order_id=o.id
LEFT JOIN design_processing_application a ON a.package_id=p.id AND a.order_id=o.id AND a.is_deleted=0
LEFT JOIN production_record r ON r.design_package_id=p.id AND r.order_id=o.id AND r.is_deleted=0
LEFT JOIN pieces x ON x.production_record_id=r.id
LEFT JOIN finished_print f ON f.production_record_id=r.id
WHERE (a.id IS NOT NULL OR k.processing=1 OR
       (k.medical IS NULL AND old.package_id IS NULL AND o.order_type=2))
  AND COALESCE(o.needs_physical_delivery,1)=1 AND o.is_deleted=0
ORDER BY o.id,p.id,r.id;
