-- MySQL 8，订单号列已按 11 号脚本归一化。仅替换生产列表旧表头、加宽质检医院列。
SET NAMES utf8mb4;
START TRANSACTION;

UPDATE sys_config s
JOIN JSON_TABLE(IF(s.config_key = 'production.column.config', s.config_value, NULL), '$.columns[*]' COLUMNS (
    pos FOR ORDINALITY, field_key VARCHAR(64) PATH '$.field', old_label VARCHAR(128) PATH '$.label'
)) c ON c.field_key = 'orderCode'
SET s.config_value = JSON_SET(s.config_value, CONCAT('$.columns[', c.pos - 1, '].label'), '订单编号')
WHERE s.is_deleted = 0 AND s.config_key = 'production.column.config' AND c.old_label = '订单流水号';

UPDATE sys_user s
JOIN JSON_TABLE(NULLIF(TRIM(s.production_column_settings), ''), '$.columns[*]' COLUMNS (
    pos FOR ORDINALITY, field_key VARCHAR(64) PATH '$.field', old_label VARCHAR(128) PATH '$.label'
)) c ON c.field_key = 'orderCode'
SET s.production_column_settings = JSON_SET(s.production_column_settings, CONCAT('$.columns[', c.pos - 1, '].label'), '订单编号')
WHERE s.is_deleted = 0 AND c.old_label = '订单流水号';

UPDATE sys_config s
JOIN JSON_TABLE(IF(s.config_key = 'quality.column.config', s.config_value, NULL), '$.columns[*]' COLUMNS (
    pos FOR ORDINALITY, field_key VARCHAR(64) PATH '$.field', old_width INT PATH '$.width'
)) c ON c.field_key = 'hospitalName'
SET s.config_value = JSON_SET(s.config_value, CONCAT('$.columns[', c.pos - 1, '].width'), 260)
WHERE s.is_deleted = 0 AND s.config_key = 'quality.column.config' AND COALESCE(c.old_width, 0) < 260;

UPDATE sys_user s
JOIN JSON_TABLE(NULLIF(TRIM(s.quality_column_settings), ''), '$.columns[*]' COLUMNS (
    pos FOR ORDINALITY, field_key VARCHAR(64) PATH '$.field', old_width INT PATH '$.width'
)) c ON c.field_key = 'hospitalName'
SET s.quality_column_settings = JSON_SET(s.quality_column_settings, CONCAT('$.columns[', c.pos - 1, '].width'), 260)
WHERE s.is_deleted = 0 AND COALESCE(c.old_width, 0) < 260;

COMMIT;
