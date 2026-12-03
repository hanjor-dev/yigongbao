-- MySQL 8：订单展示列上线前后只读核查。切换到待核对业务库后执行。
-- 查询一：五套系统默认配置，保留数组顺序、原标签、可见性、排序和列宽供比对。
-- 合并后应返回五行，每行 original_columns=1、virtual_columns=0。
SELECT config_key, JSON_VALID(config_value) AS valid_json,
       COALESCE(JSON_LENGTH(JSON_SEARCH(IF(JSON_VALID(config_value), config_value, '{}'), 'all',
           IF(config_key = 'warehouse.column.config', 'orderNo', 'orderCode'), NULL, '$.columns[*].field')), 0) AS original_columns,
       COALESCE(JSON_LENGTH(JSON_SEARCH(IF(JSON_VALID(config_value), config_value, '{}'), 'all',
           'publicOrderCode', NULL, '$.columns[*].field')), 0) AS virtual_columns,
       JSON_EXTRACT(IF(JSON_VALID(config_value), config_value, '{}'), '$.columns') AS columns_json
FROM sys_config
WHERE is_deleted = 0 AND config_key IN ('order.column.config', 'design.column.config', 'production.column.config', 'quality.column.config', 'warehouse.column.config')
ORDER BY config_key;

-- 查询二：按模块汇总未删除用户的个人设置。一人配置多个模块时分别计数。
-- configured 不含 NULL 或空串；bad_columns 包括语法无效或缺少 columns 数组的非空配置。
-- 快照中的 field 是返回对象的键，不是决定数据库查询条件的列名。
-- 合并后 has_public_field、has_unexpected_alias、duplicate_original、both_visible 均应为 0。
SELECT module_name,
       COUNT(*) AS user_count,
       SUM(has_settings) AS configured,
       SUM(has_settings AND NOT valid_json) AS invalid_json,
       SUM(has_settings AND COALESCE(JSON_TYPE(JSON_EXTRACT(doc, '$.columns')), '') <> 'ARRAY') AS bad_columns,
       SUM(COALESCE(JSON_UNQUOTE(JSON_EXTRACT(doc, '$.version')) = '2', 0)) AS version_2,
       SUM(order_path IS NOT NULL) AS has_order_field,
       SUM(public_path IS NOT NULL) AS has_public_field,
       SUM(other_path IS NOT NULL) AS has_unexpected_alias,
       SUM(COALESCE(JSON_LENGTH(JSON_SEARCH(doc, 'all', order_field, NULL, '$.columns[*].field')), 0) > 1) AS duplicate_original,
       SUM(order_path IS NOT NULL AND public_path IS NOT NULL) AS both_present,
       SUM(COALESCE(JSON_UNQUOTE(JSON_EXTRACT(doc, REPLACE(order_path, '.field', '.visible'))) = 'true', 0)
           AND COALESCE(JSON_UNQUOTE(JSON_EXTRACT(doc, REPLACE(public_path, '.field', '.visible'))) = 'true', 0)) AS both_visible
FROM (
    SELECT prepared.*,
           JSON_UNQUOTE(JSON_SEARCH(doc, 'one', order_field, NULL, '$.columns[*].field')) AS order_path,
           JSON_UNQUOTE(JSON_SEARCH(doc, 'one', 'publicOrderCode', NULL, '$.columns[*].field')) AS public_path,
           JSON_UNQUOTE(JSON_SEARCH(doc, 'one', IF(order_field = 'orderNo', 'orderCode', 'orderNo'), NULL, '$.columns[*].field')) AS other_path
    FROM (
        SELECT raw_settings.*,
               IF(settings_text IS NULL OR TRIM(settings_text) = '', 0, 1) AS has_settings,
               COALESCE(JSON_VALID(settings_text), 0) AS valid_json,
               IF(JSON_VALID(settings_text), settings_text, '{}') AS doc
        FROM (
            SELECT 'order' AS module_name, 'orderCode' AS order_field,
                   order_column_settings AS settings_text FROM sys_user WHERE is_deleted = 0
            UNION ALL
            SELECT 'design' AS module_name, 'orderCode' AS order_field,
                   design_column_settings AS settings_text FROM sys_user WHERE is_deleted = 0
            UNION ALL
            SELECT 'production' AS module_name, 'orderCode' AS order_field,
                   production_column_settings AS settings_text FROM sys_user WHERE is_deleted = 0
            UNION ALL
            SELECT 'quality' AS module_name, 'orderCode' AS order_field,
                   quality_column_settings AS settings_text FROM sys_user WHERE is_deleted = 0
            UNION ALL
            SELECT 'warehouse' AS module_name, 'orderNo' AS order_field,
                   warehouse_column_settings AS settings_text FROM sys_user WHERE is_deleted = 0
        ) AS raw_settings
    ) AS prepared
) AS labeled
GROUP BY module_name
ORDER BY module_name;
