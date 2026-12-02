-- MySQL 8.0. Run against the selected business database in a single connection.
-- First run with @apply = 0. Review the preview, then rerun with @apply = 1.
-- Pause application writes to design and production tables during the apply run.
-- Stop on the first SQL error and ROLLBACK. Do not use mysql --force.
-- Each model gets quantity pieces (default 1 for older empty/invalid quantities).
-- Existing numbers and weights are preserved. Number unnumbered non-first models
-- only when a unique original prefix can be verified. New weight and operation
-- metadata remain NULL. Offline QC is assumed. Status follows the parent stage.
SET @apply = 0;

-- Serialize concurrent apply runs for this database. A rejected session
-- cannot mutate business data even if its client continues after an error.
SET @repair_lock = CONCAT('yigongbao-model-repair:', SHA1(DATABASE()));
SET @repair_lock_acquired = IF(@apply = 1, GET_LOCK(@repair_lock, 0), 0);
-- 新版按成品计件。此旧脚本仅适用于尚未升级模型明细表的数据库。
SET @finished_product_schema = EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'production_product_model'
);
SET @write_enabled = @apply = 1 AND @finished_product_schema = 0 AND COALESCE(@repair_lock_acquired, 0) = 1;

DROP TEMPORARY TABLE IF EXISTS tmp_production_model_repair;
DROP TEMPORARY TABLE IF EXISTS tmp_production_model_numbers;
DROP TEMPORARY TABLE IF EXISTS tmp_production_model_totals;
START TRANSACTION;

CREATE TEMPORARY TABLE tmp_production_model_repair AS
WITH target AS (
    SELECT id, record_no, design_package_id, product_id, status, create_time, flow_card_file_url
    FROM production_record
    WHERE is_deleted = 0 AND @finished_product_schema = 0
),
design_models AS (
    SELECT t.id AS record_id, dp.id AS design_product_id,
           CASE WHEN dp.quantity > 0 THEN dp.quantity ELSE 1 END AS quantity,
           dp.product_name, dp.spec_name, dp.cert_no, dp.material_name, dp.color_name,
           pf.package_file_id AS print_file_id, pf.package_file_name AS file_name,
           CASE WHEN dp.create_time > t.create_time OR pf.create_time > t.create_time
                THEN 1 ELSE 0 END AS newer_than_record,
           ROW_NUMBER() OVER (PARTITION BY t.id, dp.id ORDER BY pf.sort_order, pf.id) AS file_rank,
           COUNT(*) OVER (PARTITION BY t.id, pf.package_file_id) AS model_references
    FROM target t
    JOIN design_package pkg ON pkg.id = t.design_package_id AND pkg.is_deleted = 0
    JOIN design_product dp ON dp.package_id = pkg.id
        AND dp.product_id = t.product_id AND dp.is_deleted = 0
    LEFT JOIN design_product_file pf ON pf.design_product_id = dp.id AND pf.is_deleted = 0
),
actual AS (
    SELECT pp.production_record_id AS record_id, pp.print_file_id,
           SUM(pp.is_deleted = 0) AS actual_count,
           SUM(pp.is_deleted <> 0) AS deleted_count
    FROM production_product pp
    JOIN target t ON t.id = pp.production_record_id
    GROUP BY pp.production_record_id, pp.print_file_id
),
record_actual AS (
    SELECT record_id, SUM(actual_count) AS actual_count
    FROM actual
    GROUP BY record_id
),
comparison AS (
    SELECT m.*, COALESCE(a.actual_count, 0) AS actual_count,
           COALESCE(a.deleted_count, 0) AS deleted_count
    FROM design_models m
    LEFT JOIN actual a ON a.record_id = m.record_id AND a.print_file_id = m.print_file_id
),
record_comparison AS (
    SELECT record_id, SUM(actual_count) AS matched_count,
           SUM(print_file_id IS NOT NULL AND actual_count < quantity) AS missing_models,
           MAX(CASE WHEN print_file_id IS NULL OR model_references <> 1 THEN 1 ELSE 0 END) AS ambiguous,
           MAX(newer_than_record) AS newer_source,
           MAX(CASE WHEN quantity > 999 THEN 1 ELSE 0 END) AS unsupported_quantity,
           MAX(CASE WHEN (file_rank = 1 AND actual_count < quantity) OR actual_count > quantity
                    OR (actual_count < quantity AND deleted_count > 0) THEN 1 ELSE 0 END) AS changed
    FROM comparison
    GROUP BY record_id
),
candidate AS (
    SELECT t.id AS record_id, t.record_no, t.status AS record_status, t.flow_card_file_url IS NOT NULL AND t.flow_card_file_url <> '' AS had_flow_card,
           CASE
               WHEN t.status IN (2030, 3010, 3040) THEN 'pending'
               WHEN t.status IN (3020, 3030, 4010)
                   THEN 'in_process'
               WHEN t.status IN (5010, 5020, 5030, 5040, 5050) THEN 'pass'
               WHEN t.status = 6010 THEN 'pending_warehouse_in'
               WHEN t.status = 6020 THEN 'warehoused'
               WHEN t.status = 6030 THEN 'warehouse_out'
               WHEN t.status = 8010 THEN 'completed'
               WHEN t.status = 9010 THEN 'cancelled'
           END AS product_status,
           CASE
               WHEN rc.record_id IS NULL THEN 'NO_DESIGN_SOURCE'
               WHEN rc.ambiguous = 1 THEN 'AMBIGUOUS_DESIGN_SOURCE'
               WHEN rc.missing_models = 0 THEN
                   CASE WHEN rc.newer_source = 0 AND rc.changed = 0
                             AND rc.matched_count = COALESCE(ra.actual_count, 0)
                        THEN 'NUMBER_ONLY' ELSE 'NO_MISSING_MODELS' END
               WHEN rc.newer_source = 1 THEN 'DESIGN_SOURCE_NEWER_THAN_RECORD'
               WHEN rc.unsupported_quantity = 1 THEN 'QUANTITY_OUT_OF_RANGE'
               WHEN rc.changed = 1 OR rc.matched_count <> COALESCE(ra.actual_count, 0)
                   THEN 'EXISTING_DETAILS_NEED_REVIEW'
               ELSE 'READY'
           END AS decision
    FROM target t
    LEFT JOIN record_comparison rc ON rc.record_id = t.id
    LEFT JOIN record_actual ra ON ra.record_id = t.id
)
SELECT t.record_id, t.record_no, t.record_status, t.had_flow_card, t.product_status,
       CASE WHEN t.product_status IN ('pass', 'pending_warehouse_in', 'warehoused', 'warehouse_out', 'completed')
            THEN 'pass' END AS qc_result,
       CASE WHEN t.decision = 'READY' AND t.product_status IS NULL THEN 'UNKNOWN_STATUS'
            ELSE t.decision END AS decision,
       c.design_product_id, c.file_rank, c.print_file_id, c.file_name, c.product_name, c.spec_name,
       c.cert_no, c.material_name, c.color_name, c.quantity AS expected_count,
       c.actual_count, GREATEST(c.quantity - c.actual_count, 0) AS missing_count
FROM candidate t
LEFT JOIN comparison c ON c.record_id = t.record_id
WHERE t.decision <> 'NO_MISSING_MODELS'
  AND (t.decision NOT IN ('READY', 'NUMBER_ONLY') OR c.file_rank > 1);

SELECT decision, COUNT(DISTINCT record_id) AS records,
       COALESCE(SUM(missing_count), 0) AS missing_pieces
FROM tmp_production_model_repair
WHERE decision <> 'NUMBER_ONLY' AND (decision <> 'READY' OR missing_count > 0)
GROUP BY decision
ORDER BY decision;

SELECT record_no, record_status, decision, print_file_id, file_name,
       expected_count, actual_count, missing_count, product_status
FROM tmp_production_model_repair
WHERE decision <> 'NUMBER_ONLY' AND (decision <> 'READY' OR missing_count > 0)
ORDER BY decision, record_id, design_product_id, print_file_id;

-- Reconcile earlier backfills independently of new inserts and number updates.
-- NUMBER_ONLY proves all current model counts match their historical design.
CREATE TEMPORARY TABLE tmp_production_model_totals AS
SELECT r.record_id, r.record_no, r.had_flow_card, pr.total_product_count AS old_total,
       COUNT(pp.id) AS actual_total
FROM (
    SELECT DISTINCT record_id, record_no, had_flow_card
    FROM tmp_production_model_repair
    WHERE decision = 'NUMBER_ONLY'
) r
JOIN production_record pr ON pr.id = r.record_id
JOIN production_product pp ON pp.production_record_id = r.record_id AND pp.is_deleted = 0
GROUP BY r.record_id, r.record_no, r.had_flow_card, pr.total_product_count
HAVING pr.total_product_count <> COUNT(pp.id);

SELECT record_no, old_total, actual_total
FROM tmp_production_model_totals
ORDER BY record_id;

-- Plan numbers for both already repaired products and rows this run will create.
-- Only non-first design files are eligible. The old bug could not generate them.
CREATE TEMPORARY TABLE tmp_production_model_numbers AS
WITH digits AS (
    SELECT 0 AS n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
    UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9
),
slots AS (
    SELECT 100 * hundreds.n + 10 * tens.n + units.n AS n
    FROM digits hundreds CROSS JOIN digits tens CROSS JOIN digits units
),
requests AS (
    SELECT r.record_id, r.record_no, r.had_flow_card, r.design_product_id,
           r.print_file_id, r.file_name, s.n AS insertion_slot, pp.id AS existing_product_id
    FROM tmp_production_model_repair r
    JOIN slots s ON s.n BETWEEN 0 AND r.missing_count
    LEFT JOIN production_product pp ON s.n = 0 AND pp.production_record_id = r.record_id
        AND pp.print_file_id = r.print_file_id AND pp.is_deleted = 0
        AND (pp.product_no IS NULL OR TRIM(pp.product_no) = '')
    WHERE r.decision IN ('READY', 'NUMBER_ONLY') AND (s.n > 0 OR pp.id IS NOT NULL)
),
ordered_requests AS (
    SELECT r.*,
           ROW_NUMBER() OVER (
               PARTITION BY record_id ORDER BY design_product_id, print_file_id, insertion_slot, existing_product_id
           ) AS request_rank,
           COUNT(*) OVER (PARTITION BY record_id) AS required_slots
    FROM requests r
),
record_context AS (
    SELECT pr.id AS record_id, pr.print_device_id, pr.production_batch_no,
           REGEXP_SUBSTR(pr.print_device_code, '[0-9]+$') AS device_suffix
    FROM production_record pr
    WHERE pr.is_deleted = 0
),
prefix_evidence AS (
    SELECT c.record_id, c.print_device_id,
           COUNT(pp.id) AS numbered_pieces,
           COUNT(DISTINCT LEFT(pp.product_no, 12)) AS prefixes,
           MIN(LEFT(pp.product_no, 12)) AS number_prefix,
           SUM(CASE WHEN pp.id IS NOT NULL AND (
                    NOT REGEXP_LIKE(pp.product_no, '^[0-9]{6}[A-Z][0-9]{7}$', 'c')
                    OR RIGHT(pp.product_no, 2) = '00'
                    OR c.production_batch_no IS NULL
                    OR LEFT(pp.product_no, 6) <> c.production_batch_no
                    OR c.device_suffix IS NULL
                    OR CAST(c.device_suffix AS UNSIGNED) NOT BETWEEN 1 AND 999
                    OR SUBSTRING(pp.product_no, 8, 3) <> LPAD(CAST(c.device_suffix AS UNSIGNED), 3, '0')
                ) THEN 1 ELSE 0 END) AS invalid_numbers
    FROM record_context c
    LEFT JOIN production_product pp ON pp.production_record_id = c.record_id
        AND pp.is_deleted = 0 AND pp.product_no IS NOT NULL AND TRIM(pp.product_no) <> ''
    GROUP BY c.record_id, c.print_device_id
),
prefix_owners AS (
    SELECT LEFT(product_no, 12) AS number_prefix, COUNT(DISTINCT production_record_id) AS record_count
    FROM production_product
    WHERE is_deleted = 0 AND product_no IS NOT NULL AND product_no <> ''
    GROUP BY LEFT(product_no, 12)
),
prefix_decision AS (
    SELECT e.*,
           CASE
               WHEN e.print_device_id IS NULL AND e.numbered_pieces = 0 THEN 'WAITING_FOR_DEVICE'
               WHEN e.print_device_id IS NULL OR e.numbered_pieces = 0 OR e.invalid_numbers > 0
                   THEN 'UNVERIFIED_PREFIX'
               WHEN e.prefixes <> 1 OR o.record_count <> 1 THEN 'AMBIGUOUS_PREFIX'
               ELSE 'READY'
           END AS number_decision
    FROM prefix_evidence e
    LEFT JOIN prefix_owners o ON o.number_prefix = e.number_prefix
),
used_numbers AS (
    SELECT DISTINCT product_no
    FROM production_product
    WHERE product_no IS NOT NULL AND product_no <> ''
),
free_slots AS (
    SELECT e.record_id, CONCAT(e.number_prefix, LPAD(s.n, 2, '0')) AS proposed_number,
           ROW_NUMBER() OVER (PARTITION BY e.record_id ORDER BY s.n) AS slot_rank,
           COUNT(*) OVER (PARTITION BY e.record_id) AS available_slots
    FROM prefix_decision e
    JOIN slots s ON s.n BETWEEN 1 AND 99
    LEFT JOIN used_numbers u ON u.product_no = CONCAT(e.number_prefix, LPAD(s.n, 2, '0'))
    WHERE e.number_decision = 'READY' AND u.product_no IS NULL
)
SELECT r.record_id, r.record_no, r.had_flow_card, r.print_file_id, r.file_name,
       r.insertion_slot, r.existing_product_id,
       CASE WHEN e.number_decision = 'READY'
                 AND COALESCE(s.available_slots, 0) >= r.required_slots
            THEN s.proposed_number END AS product_no,
       CASE WHEN e.number_decision = 'READY'
                 AND COALESCE(s.available_slots, 0) < r.required_slots
            THEN 'SEQUENCE_EXHAUSTED' ELSE e.number_decision END AS number_decision
FROM ordered_requests r
JOIN prefix_decision e ON e.record_id = r.record_id
LEFT JOIN free_slots s ON s.record_id = r.record_id AND s.slot_rank = r.request_rank;

SELECT number_decision, COUNT(DISTINCT record_id) AS records, COUNT(*) AS products
FROM tmp_production_model_numbers
GROUP BY number_decision
ORDER BY number_decision;

SELECT record_no, print_file_id, file_name, existing_product_id, insertion_slot, product_no, number_decision
FROM tmp_production_model_numbers
ORDER BY record_id, print_file_id, insertion_slot, existing_product_id;

-- Generate 1..999 without changing the session recursion limit.
INSERT INTO production_product (
    production_record_id, print_file_id, product_name, spec_name, cert_no,
    material_name, color_name, file_name, product_no, weight, status, qc_result
)
WITH digits AS (
    SELECT 0 AS n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
    UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9
),
pieces AS (
    SELECT 100 * hundreds.n + 10 * tens.n + units.n AS n
    FROM digits hundreds CROSS JOIN digits tens CROSS JOIN digits units
)
SELECT r.record_id, r.print_file_id, r.product_name, r.spec_name, r.cert_no,
       r.material_name, r.color_name, r.file_name, n.product_no, NULL, r.product_status, r.qc_result
FROM tmp_production_model_repair r
JOIN pieces p ON p.n BETWEEN 1 AND r.missing_count
LEFT JOIN tmp_production_model_numbers n ON n.record_id = r.record_id
    AND n.print_file_id = r.print_file_id AND n.insertion_slot = p.n
WHERE @write_enabled = 1 AND r.decision = 'READY'
ORDER BY r.record_id, r.design_product_id, r.print_file_id, p.n;

SET @inserted_count = ROW_COUNT();

UPDATE production_record pr
JOIN (
    SELECT record_id, SUM(CASE WHEN qc_result = 'pass' THEN missing_count ELSE 0 END) AS qualified_added
    FROM tmp_production_model_repair
    WHERE decision = 'READY'
    GROUP BY record_id
) repaired ON repaired.record_id = pr.id
SET pr.total_product_count = (
    SELECT COUNT(*) FROM production_product pp
    WHERE pp.production_record_id = pr.id AND pp.is_deleted = 0
),
    pr.qualified_count = pr.qualified_count + repaired.qualified_added,
    pr.content_update_time = CURRENT_TIMESTAMP,
    pr.flow_card_file_url = NULL,
    pr.flow_card_generate_time = NULL
WHERE @write_enabled = 1 AND @inserted_count > 0;

UPDATE production_product pp
JOIN tmp_production_model_numbers n ON n.existing_product_id = pp.id
SET pp.product_no = n.product_no
WHERE @write_enabled = 1 AND n.product_no IS NOT NULL
  AND pp.is_deleted = 0 AND (pp.product_no IS NULL OR TRIM(pp.product_no) = '');

SET @numbered_existing_count = ROW_COUNT();

UPDATE production_record pr
JOIN (
    SELECT DISTINCT record_id
    FROM tmp_production_model_numbers
    WHERE existing_product_id IS NOT NULL AND product_no IS NOT NULL
) numbered ON numbered.record_id = pr.id
SET pr.content_update_time = CURRENT_TIMESTAMP,
    pr.flow_card_file_url = NULL,
    pr.flow_card_generate_time = NULL
WHERE @write_enabled = 1 AND @numbered_existing_count > 0;

UPDATE production_record pr
JOIN tmp_production_model_totals t ON t.record_id = pr.id
SET pr.total_product_count = t.actual_total,
    pr.content_update_time = CURRENT_TIMESTAMP,
    pr.flow_card_file_url = NULL,
    pr.flow_card_generate_time = NULL
WHERE @write_enabled = 1 AND pr.is_deleted = 0 AND pr.total_product_count = t.old_total;

SET @reconciled_total_count = ROW_COUNT();

COMMIT;

SELECT @apply AS apply_mode, @write_enabled AS write_enabled,
       @inserted_count AS inserted_count, @numbered_existing_count AS numbered_existing_count,
       @reconciled_total_count AS reconciled_total_count,
       CASE WHEN @finished_product_schema = 1 THEN 'SUPERSEDED_BY_MERGED_PRODUCT_REPAIR'
            WHEN @apply = 1 AND @write_enabled = 0 THEN 'REPAIR_LOCK_UNAVAILABLE' END AS apply_error;

-- Regenerate these previously saved flow cards through the application.
SELECT DISTINCT record_id, record_no
FROM tmp_production_model_repair
WHERE @write_enabled = 1 AND @inserted_count > 0 AND decision = 'READY'
  AND missing_count > 0 AND had_flow_card = 1
UNION
SELECT record_id, record_no
FROM tmp_production_model_numbers
WHERE @write_enabled = 1 AND @numbered_existing_count > 0
  AND existing_product_id IS NOT NULL AND product_no IS NOT NULL AND had_flow_card = 1
UNION
SELECT record_id, record_no
FROM tmp_production_model_totals
WHERE @write_enabled = 1 AND @reconciled_total_count > 0 AND had_flow_card = 1
ORDER BY record_id;

DO IF(@repair_lock_acquired = 1, RELEASE_LOCK(@repair_lock), NULL);
DROP TEMPORARY TABLE IF EXISTS tmp_production_model_repair;
DROP TEMPORARY TABLE IF EXISTS tmp_production_model_numbers;
DROP TEMPORARY TABLE IF EXISTS tmp_production_model_totals;
