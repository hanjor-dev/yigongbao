-- 按文件 ID 查数据包内文件、按文件登记 URL 查生产流转卡。
-- 有相同首列的可用索引时复用，支持重复执行和在已初始化的新库上执行。
SET @file_owner_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE()
    AND table_name = 'design_package_file' AND column_name = 'file_id'
    AND seq_in_index = 1 AND is_visible = 'YES'
), 'SELECT 1', 'ALTER TABLE design_package_file ADD INDEX idx_design_package_file_file_id (file_id)');
PREPARE file_owner_index FROM @file_owner_ddl;
EXECUTE file_owner_index;
DEALLOCATE PREPARE file_owner_index;

SET @file_owner_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE()
    AND table_name = 'production_record' AND column_name = 'flow_card_file_url'
    AND seq_in_index = 1 AND is_visible = 'YES'
), 'SELECT 1', 'ALTER TABLE production_record ADD INDEX idx_production_flow_card_url (flow_card_file_url)');
PREPARE file_owner_index FROM @file_owner_ddl;
EXECUTE file_owner_index;
DEALLOCATE PREPARE file_owner_index;
