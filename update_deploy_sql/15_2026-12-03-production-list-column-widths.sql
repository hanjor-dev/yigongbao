-- MySQL 8。在独立连接执行。仅加宽指定字段，保留用户列顺序、可见性及已有的更大宽度。
SET NAMES utf8mb4;
DROP FUNCTION IF EXISTS ygb_widen_columns_20261203;
DELIMITER //
CREATE FUNCTION ygb_widen_columns_20261203(original_doc LONGTEXT, widths JSON)
RETURNS LONGTEXT CHARACTER SET utf8mb4 DETERMINISTIC NO SQL SQL SECURITY INVOKER
BEGIN
    DECLARE doc JSON;
    DECLARE i, target_width INT DEFAULT 0;
    DECLARE col_path, field_key VARCHAR(255);
    DECLARE changed BOOLEAN DEFAULT FALSE;
    IF original_doc IS NULL OR TRIM(original_doc) = '' THEN RETURN original_doc; END IF;
    SET doc = CAST(original_doc AS JSON);
    WHILE i < JSON_LENGTH(doc, '$.columns') DO
        SET col_path = CONCAT('$.columns[', i, ']');
        SET field_key = JSON_UNQUOTE(JSON_EXTRACT(doc, CONCAT(col_path, '.field')));
        SET target_width = JSON_EXTRACT(widths, CONCAT('$.', JSON_QUOTE(field_key)));
        IF target_width IS NOT NULL AND COALESCE(CAST(NULLIF(JSON_UNQUOTE(
                JSON_EXTRACT(doc, CONCAT(col_path, '.width'))), 'null') AS SIGNED), 0) < target_width THEN
            SET doc = JSON_SET(doc, CONCAT(col_path, '.width'), target_width);
            SET changed = TRUE;
        END IF;
        SET i = i + 1;
    END WHILE;
    RETURN IF(changed, CAST(doc AS CHAR CHARACTER SET utf8mb4), original_doc);
END//
DELIMITER ;

SET @production_widths = JSON_OBJECT('designPackageCode', 200);
SET @quality_widths = JSON_OBJECT('designPackageCode', 200, 'orderCode', 180, 'orgName', 280);
SET @warehouse_widths = JSON_OBJECT('designPackageCode', 200, 'hospitalName', 240, 'patientName', 140);

START TRANSACTION;
UPDATE sys_config
SET config_value = ygb_widen_columns_20261203(config_value, CASE config_key
    WHEN 'production.column.config' THEN @production_widths
    WHEN 'quality.column.config' THEN @quality_widths
    WHEN 'warehouse.column.config' THEN @warehouse_widths END)
WHERE is_deleted = 0 AND config_key IN ('production.column.config', 'quality.column.config', 'warehouse.column.config');

UPDATE sys_user SET
    production_column_settings = ygb_widen_columns_20261203(production_column_settings, @production_widths),
    quality_column_settings = ygb_widen_columns_20261203(quality_column_settings, @quality_widths),
    warehouse_column_settings = ygb_widen_columns_20261203(warehouse_column_settings, @warehouse_widths)
WHERE is_deleted = 0 AND (production_column_settings IS NOT NULL
    OR quality_column_settings IS NOT NULL OR warehouse_column_settings IS NOT NULL);
COMMIT;
DROP FUNCTION ygb_widen_columns_20261203;
