-- 在目标业务库逐表补列。已存在的列需满足接口依赖的类型、默认值和非空约束。
DROP PROCEDURE IF EXISTS migrate_20261127_order_provide_udi;
DELIMITER $$
CREATE PROCEDURE migrate_20261127_order_provide_udi(IN target_table VARCHAR(64))
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = target_table AND column_name = 'provide_udi'
    ) THEN
        IF target_table = 'order_draft' THEN
            ALTER TABLE order_draft ADD COLUMN provide_udi TINYINT NOT NULL DEFAULT 0
                COMMENT '提供UDI码（0否，1是）' AFTER order_type;
        ELSEIF target_table = 'order_main' THEN
            ALTER TABLE order_main ADD COLUMN provide_udi TINYINT NOT NULL DEFAULT 0
                COMMENT '提供UDI码（0否，1是）' AFTER order_type;
        END IF;
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = target_table AND column_name = 'provide_udi'
          AND data_type = 'tinyint' AND is_nullable = 'NO' AND column_default = '0'
          AND generation_expression = ''
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Unexpected provide_udi definition; inspect target schema';
    END IF;
END$$
DELIMITER ;
CALL migrate_20261127_order_provide_udi('order_draft');
CALL migrate_20261127_order_provide_udi('order_main');
DROP PROCEDURE migrate_20261127_order_provide_udi;
