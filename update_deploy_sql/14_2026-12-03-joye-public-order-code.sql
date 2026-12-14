-- MySQL 8。部署 JOYE 发号版本前执行；只升级结构，保留历史展示号。
-- 单条 ALTER 同时重建函数唯一索引，避免其隐藏列仍截断 15 位号。
DROP PROCEDURE IF EXISTS ygb_upgrade_public_order_code_20261203;
DELIMITER //
CREATE PROCEDURE ygb_upgrade_public_order_code_20261203()
SQL SECURITY INVOKER
BEGIN
    DECLARE col_width INT;
    DECLARE index_rule VARCHAR(255);
    DECLARE col_charset, col_collation VARCHAR(64);
    SELECT MAX(character_maximum_length), MAX(character_set_name), MAX(collation_name)
      INTO col_width, col_charset, col_collation
      FROM information_schema.columns
     WHERE table_schema=DATABASE() AND table_name='order_main' AND column_name='public_order_code'
       AND data_type='varchar' AND is_nullable='NO' AND column_default IS NULL AND extra='';
    IF col_width IS NULL OR col_width NOT BETWEEN 12 AND 32 OR NOT EXISTS (
        SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE()
            AND table_name='order_main' AND engine='InnoDB'
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Unexpected order_main schema; review column and engine before proceeding';
    END IF;

    SELECT MAX(LOWER(REGEXP_REPLACE(expression, '[[:space:]()`]', '')))
      INTO index_rule FROM information_schema.statistics
     WHERE table_schema=DATABASE() AND table_name='order_main' AND index_name='uk_order_main_public_code'
       AND non_unique=0 AND seq_in_index=1;
    IF index_rule IS NULL OR index_rule NOT IN (
           'casewhenis_deleted=0thenpublic_order_codeelsenullend',
           'casewhenis_deleted=0orchar_lengthpublic_order_code=15thenpublic_order_codeelsenullend')
       OR (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE()
            AND table_name='order_main' AND index_name='uk_order_main_public_code')<>1 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected public code unique index';
    END IF;
    IF col_width<32 OR index_rule='casewhenis_deleted=0thenpublic_order_codeelsenullend' THEN
        -- MySQL 8 的函数索引隐藏列可保留旧宽度；在同一条原子 ALTER 中重建。
        SET @joye_ddl=CONCAT('ALTER TABLE order_main DROP INDEX uk_order_main_public_code, MODIFY public_order_code VARCHAR(32) CHARACTER SET ',
            col_charset,' COLLATE ',col_collation,' NOT NULL COMMENT ''订单虚拟单号'',',
            ' ADD UNIQUE INDEX uk_order_main_public_code ((CASE WHEN is_deleted=0 OR CHAR_LENGTH(public_order_code)=15 THEN public_order_code ELSE NULL END))');
        PREPARE widen_code FROM @joye_ddl;
        EXECUTE widen_code;
        DEALLOCATE PREPARE widen_code;
    END IF;
END//
DELIMITER ;
CALL ygb_upgrade_public_order_code_20261203();
DROP PROCEDURE ygb_upgrade_public_order_code_20261203;
