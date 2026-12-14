-- 在步骤 05 完成后的目标库执行。旧版本没有确认记录，已归档申请继续按原归档文件读取。
SET @processing_confirmation_ddl = IF(EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'design_processing_application_document'
      AND column_name = 'confirmed_at'
), 'SELECT 1', 'ALTER TABLE design_processing_application_document ADD COLUMN confirmed_at DATETIME NULL COMMENT ''设计师确认此文件版本的时间'' AFTER generated_at');
PREPARE processing_confirmation_stmt FROM @processing_confirmation_ddl;
EXECUTE processing_confirmation_stmt;
DEALLOCATE PREPARE processing_confirmation_stmt;
