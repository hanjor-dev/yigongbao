-- 自动备份按订单创建时间成熟窗口筛选所需索引。
SET NAMES utf8mb4 COLLATE utf8mb4_0900_ai_ci;

SET @backup_maturity_index_exists := (
    SELECT COUNT(*)
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'order_backup_candidate'
      AND index_name = 'idx_backup_candidate_maturity'
);
SET @backup_maturity_index_sql := IF(
    @backup_maturity_index_exists = 0,
    'ALTER TABLE order_backup_candidate ADD INDEX idx_backup_candidate_maturity (event_status, is_deleted, order_created_at, eligible_at, event_id)',
    'SELECT 1'
);
PREPARE backup_maturity_index_stmt FROM @backup_maturity_index_sql;
EXECUTE backup_maturity_index_stmt;
DEALLOCATE PREPARE backup_maturity_index_stmt;
