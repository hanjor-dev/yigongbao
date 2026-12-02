-- 设计阶段取消本地打印可能同时保存数百张卡的提交与批准快照。
SET @print_cancel_diff_type = (
    SELECT DATA_TYPE FROM INFORMATION_SCHEMA.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'order_modification_apply' AND COLUMN_NAME = 'modification_diff'
);
SET @print_cancel_ddl = IF(@print_cancel_diff_type IN ('mediumtext','longtext'), 'SELECT 1',
    'ALTER TABLE order_modification_apply MODIFY COLUMN modification_diff MEDIUMTEXT NULL COMMENT ''变更差异（结构化差异JSON，用于审核界面展示）''');
PREPARE update_print_cancel_capacity FROM @print_cancel_ddl;
EXECUTE update_print_cancel_capacity;
DEALLOCATE PREPARE update_print_cancel_capacity;
