-- PC 提单取类型 18 的第一个启用子项。名称使用描述文字，时段由 dict_value 维护。
-- 09:00-24:00 取自前端默认值。已有配置保留；层级冲突、禁用或其他启用项需先核实。
DROP PROCEDURE IF EXISTS migrate_20261127_order_work_hours;
DELIMITER $$
CREATE PROCEDURE migrate_20261127_order_work_hours()
BEGIN
    DECLARE root_id BIGINT;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;
    INSERT INTO sys_dict (parent_id, dict_code, dict_name, dict_value, level, sort, status)
    SELECT 0, '18', '工作时段', NULL, 1, 18, 1
    WHERE NOT EXISTS (SELECT 1 FROM sys_dict WHERE dict_code = '18' AND is_deleted = 0);

    SELECT id INTO root_id FROM sys_dict
    WHERE dict_code = '18' AND parent_id = 0 AND level = 1 AND status = 1 AND is_deleted = 0
    FOR UPDATE;
    IF root_id IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Inspect dictionary 18: expected an enabled root';
    END IF;
    IF EXISTS (SELECT 1 FROM sys_dict WHERE parent_id = root_id AND dict_code <> '18.1'
               AND status = 1 AND is_deleted = 0) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Inspect dictionary 18: another enabled child exists';
    END IF;

    INSERT INTO sys_dict (parent_id, dict_code, dict_name, dict_value, level, sort, status)
    SELECT root_id, '18.1', '订单工作时段', '09:00-24:00', 2, 1, 1
    WHERE NOT EXISTS (SELECT 1 FROM sys_dict WHERE dict_code = '18.1' AND is_deleted = 0);

    IF NOT EXISTS (SELECT 1 FROM sys_dict WHERE dict_code = '18.1' AND parent_id = root_id
                   AND level = 2 AND status = 1 AND is_deleted = 0) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Inspect dictionary 18.1: expected an enabled child of 18';
    END IF;
    COMMIT;
END$$
DELIMITER ;
CALL migrate_20261127_order_work_hours();
DROP PROCEDURE migrate_20261127_order_work_hours;

SELECT id, parent_id, dict_code, dict_name, dict_value, sort, status
FROM sys_dict WHERE dict_code IN ('18', '18.1') AND is_deleted = 0 ORDER BY level;
