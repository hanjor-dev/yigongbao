-- MySQL 8 / InnoDB。正式业务订单号合并为单列；仅修改生效中的列配置。
-- 先部署能在读、保存、默认值和导出时归一化列键的版本，再运行本脚本。
-- 用 mysql 客户端在目标库执行（使用专用连接，不带 --force）；需要 CREATE/ALTER ROUTINE。
-- 可先导出两个配置表的受影响列，另见 sql/check-order-public-code-column-settings.sql。
SET NAMES utf8mb4;
DROP PROCEDURE IF EXISTS ygb_migrate_order_display_columns_20261202;
DELIMITER //
CREATE PROCEDURE ygb_migrate_order_display_columns_20261202()
SQL SECURITY INVOKER
BEGIN
    DECLARE done INT DEFAULT 0;
    DECLARE src, mod_name, canonical_key, default_label VARCHAR(40);
    DECLARE row_id BIGINT;
    DECLARE original_text LONGTEXT;
    DECLARE doc JSON;
    DECLARE idx, n, keep_idx, priority_no, best_priority, matched INT;
    DECLARE field_name, label_text LONGTEXT;
    DECLARE item_path VARCHAR(50);
    DECLARE any_visible BOOLEAN;
    DECLARE system_changed, personal_changed INT DEFAULT 0;
    DECLARE msg VARCHAR(128);
    DECLARE configs CURSOR FOR
        SELECT 'system', SUBSTRING_INDEX(config_key, '.', 1), id, config_value
        FROM sys_config WHERE is_deleted = 0 AND config_key IN
            ('order.column.config','design.column.config','production.column.config',
             'quality.column.config','warehouse.column.config')
        UNION ALL SELECT 'user', 'order', id, order_column_settings FROM sys_user
            WHERE is_deleted = 0 AND order_column_settings IS NOT NULL AND TRIM(order_column_settings) <> ''
        UNION ALL SELECT 'user', 'design', id, design_column_settings FROM sys_user
            WHERE is_deleted = 0 AND design_column_settings IS NOT NULL AND TRIM(design_column_settings) <> ''
        UNION ALL SELECT 'user', 'production', id, production_column_settings FROM sys_user
            WHERE is_deleted = 0 AND production_column_settings IS NOT NULL AND TRIM(production_column_settings) <> ''
        UNION ALL SELECT 'user', 'quality', id, quality_column_settings FROM sys_user
            WHERE is_deleted = 0 AND quality_column_settings IS NOT NULL AND TRIM(quality_column_settings) <> ''
        UNION ALL SELECT 'user', 'warehouse', id, warehouse_column_settings FROM sys_user
            WHERE is_deleted = 0 AND warehouse_column_settings IS NOT NULL AND TRIM(warehouse_column_settings) <> '';
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = 1;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;
    OPEN configs;
    config_loop: LOOP
        FETCH configs INTO src, mod_name, row_id, original_text;
        IF done THEN LEAVE config_loop; END IF;
        SET canonical_key = IF(mod_name = 'warehouse', 'orderNo', 'orderCode');
        SET default_label = CASE mod_name WHEN 'production' THEN '订单流水号'
            WHEN 'quality' THEN '订单号' WHEN 'warehouse' THEN '订单号' ELSE '订单编号' END;
        IF COALESCE(JSON_VALID(original_text), 0) = 0 THEN
            SET msg = CONCAT('Invalid column configuration: ', src, '/', mod_name, '/', row_id);
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = msg;
        END IF;
        SET doc = CAST(original_text AS JSON);
        IF COALESCE(JSON_TYPE(JSON_EXTRACT(doc, '$.columns')), '') <> 'ARRAY' THEN
            SET msg = CONCAT('Missing columns array: ', src, '/', mod_name, '/', row_id);
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = msg;
        END IF;

        SET idx = 0, n = JSON_LENGTH(doc, '$.columns'), keep_idx = -1,
            best_priority = 4, matched = 0, any_visible = FALSE;
        WHILE idx < n DO
            SET item_path = CONCAT('$.columns[', idx, ']');
            SET field_name = JSON_UNQUOTE(JSON_EXTRACT(doc, CONCAT(item_path, '.field')));
            -- 优先保留模块原订单列，再选历史别名，最后选单独的虚拟单号列。
            SET priority_no = CASE WHEN BINARY field_name = BINARY canonical_key THEN 1
                WHEN BINARY field_name IN ('orderCode', 'orderNo') THEN 2
                WHEN BINARY field_name = 'publicOrderCode' THEN 3 ELSE 4 END;
            IF priority_no < 4 THEN
                SET matched = matched + 1;
                IF JSON_UNQUOTE(JSON_EXTRACT(doc, CONCAT(item_path, '.visible'))) = 'true' THEN
                    SET any_visible = TRUE;
                END IF;
                IF priority_no < best_priority THEN
                    SET best_priority = priority_no, keep_idx = idx;
                END IF;
            END IF;
            SET idx = idx + 1;
        END WHILE;
        IF matched = 0 THEN
            IF src = 'system' THEN
                SET msg = CONCAT('No order column in system config: ', mod_name);
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = msg;
            END IF;
            ITERATE config_loop;
        END IF;

        SET item_path = CONCAT('$.columns[', keep_idx, ']');
        SET label_text = JSON_UNQUOTE(JSON_EXTRACT(doc, CONCAT(item_path, '.label')));
        IF matched = 1 AND best_priority = 1 AND label_text IS NOT NULL
                AND TRIM(label_text) NOT IN ('', '虚拟单号') THEN
            ITERATE config_loop;
        END IF;
        SET doc = JSON_SET(doc, CONCAT(item_path, '.field'), canonical_key);
        IF best_priority = 3 OR label_text IS NULL OR TRIM(label_text) IN ('', '虚拟单号') THEN
            SET doc = JSON_SET(doc, CONCAT(item_path, '.label'), default_label);
        END IF;
        IF any_visible THEN
            SET doc = JSON_SET(doc, CONCAT(item_path, '.visible'), CAST('true' AS JSON));
        END IF;
        -- 倒序移除其余别名项，保留剩余列的数组顺序、sort、宽度、固定位置和扩展属性。
        SET idx = n - 1;
        WHILE idx >= 0 DO
            SET item_path = CONCAT('$.columns[', idx, ']');
            IF idx <> keep_idx AND BINARY JSON_UNQUOTE(JSON_EXTRACT(doc, CONCAT(item_path, '.field')))
                    IN ('orderCode','orderNo','publicOrderCode') THEN
                SET doc = JSON_REMOVE(doc, item_path);
            END IF;
            SET idx = idx - 1;
        END WHILE;

        -- 只更新读取时的那一份配置。并发保存导致原文变化时整批回滚，可重新运行。
        IF src = 'system' THEN
            UPDATE sys_config SET config_value = doc
            WHERE id = row_id AND is_deleted = 0 AND BINARY config_value = BINARY original_text;
        ELSE
            UPDATE sys_user SET
                order_column_settings = IF(mod_name = 'order', doc, order_column_settings),
                design_column_settings = IF(mod_name = 'design', doc, design_column_settings),
                production_column_settings = IF(mod_name = 'production', doc, production_column_settings),
                quality_column_settings = IF(mod_name = 'quality', doc, quality_column_settings),
                warehouse_column_settings = IF(mod_name = 'warehouse', doc, warehouse_column_settings)
            WHERE id = row_id AND is_deleted = 0 AND BINARY original_text = BINARY
                (CASE mod_name WHEN 'order' THEN order_column_settings WHEN 'design' THEN design_column_settings
                 WHEN 'production' THEN production_column_settings WHEN 'quality' THEN quality_column_settings
                 WHEN 'warehouse' THEN warehouse_column_settings END);
        END IF;
        IF ROW_COUNT() <> 1 THEN
            SET msg = CONCAT('Concurrent config change; rerun migration: ', src, '/', mod_name, '/', row_id);
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = msg;
        END IF;
        IF src = 'system' THEN SET system_changed = system_changed + 1;
        ELSE SET personal_changed = personal_changed + 1; END IF;
    END LOOP;
    CLOSE configs;
    COMMIT;
    SELECT system_changed AS system_configs_merged, personal_changed AS personal_configs_merged;
END//
DELIMITER ;
CALL ygb_migrate_order_display_columns_20261202();
DROP PROCEDURE ygb_migrate_order_display_columns_20261202;
