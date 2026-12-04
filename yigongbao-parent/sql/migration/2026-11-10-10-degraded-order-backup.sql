-- 降级订单备份：线上清单/凭证关系状态证据。
-- MySQL 8；可重复执行。历史 order_backup_receipt 均为真实严格备份，回填 COMPLETE。

DROP PROCEDURE IF EXISTS add_degraded_online_column;
DELIMITER $$
CREATE PROCEDURE add_degraded_online_column(
    IN p_table VARCHAR(64), IN p_name VARCHAR(64), IN p_definition VARCHAR(1024))
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = p_table AND column_name = p_name
  ) THEN
    SET @degraded_online_ddl = CONCAT('ALTER TABLE `', p_table, '` ADD COLUMN ', p_definition);
    PREPARE degraded_online_stmt FROM @degraded_online_ddl;
    EXECUTE degraded_online_stmt;
    DEALLOCATE PREPARE degraded_online_stmt;
  END IF;
END$$
DELIMITER ;

CALL add_degraded_online_column('order_backup_receipt', 'backup_completeness',
  'backup_completeness VARCHAR(32) NULL COMMENT ''COMPLETE/INCOMPLETE'' AFTER receipt_version');
CALL add_degraded_online_column('order_backup_receipt', 'relation_gap_count',
  'relation_gap_count INT NULL COMMENT ''关系缺口数量'' AFTER backup_completeness');
CALL add_degraded_online_column('order_backup_receipt', 'relation_gap_hash',
  'relation_gap_hash CHAR(64) NULL COMMENT ''规范化关系缺口摘要'' AFTER relation_gap_count');
CALL add_degraded_online_column('order_backup_receipt', 'relationship_state_hash',
  'relationship_state_hash CHAR(64) NULL COMMENT ''资产与关系缺口联合状态摘要'' AFTER relation_gap_hash');

UPDATE order_backup_receipt
SET backup_completeness = 'COMPLETE',
    relation_gap_count = 0
WHERE backup_completeness IS NULL;

-- 历史行的两个摘要允许为空；新回执由应用层强制写入 v2 摘要。
ALTER TABLE order_backup_receipt
    MODIFY COLUMN backup_completeness VARCHAR(32) NOT NULL DEFAULT 'COMPLETE' COMMENT 'COMPLETE/INCOMPLETE',
    MODIFY COLUMN relation_gap_count INT NOT NULL DEFAULT 0 COMMENT '关系缺口数量';

CALL add_degraded_online_column('order_restore_session', 'manifest_schema_version',
  'manifest_schema_version INT NOT NULL DEFAULT 1 COMMENT ''备份清单协议版本'' AFTER relation_set_hash');
CALL add_degraded_online_column('order_restore_session', 'backup_completeness',
  'backup_completeness VARCHAR(32) NOT NULL DEFAULT ''COMPLETE'' COMMENT ''COMPLETE/INCOMPLETE'' AFTER manifest_schema_version');
CALL add_degraded_online_column('order_restore_session', 'relationship_state_hash',
  'relationship_state_hash CHAR(64) NULL COMMENT ''v2关系状态摘要'' AFTER backup_completeness');

CALL add_degraded_online_column('order_restore_plan', 'relationship_state_hash',
  'relationship_state_hash CHAR(64) NULL COMMENT ''准备时v2关系状态摘要'' AFTER relation_set_hash');
CALL add_degraded_online_column('order_restore_plan', 'relation_gaps_json',
  'relation_gaps_json JSON NULL COMMENT ''备份关系缺口证据'' AFTER relationship_state_hash');

DROP PROCEDURE IF EXISTS add_degraded_online_column;
