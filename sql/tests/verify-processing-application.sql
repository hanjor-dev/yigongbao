-- 已加载 DDL 和迁移的临时 MySQL 库；任一断言失败时抛出 SQL 错误。
DROP PROCEDURE IF EXISTS verify_processing_application;
DELIMITER //
CREATE PROCEDURE verify_processing_application()
BEGIN
    IF (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()
        AND table_name IN ('design_processing_application','design_processing_application_item',
                           'design_processing_application_document')) <> 3 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing processing application tables';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='production_record' AND column_name='processing_application_id' AND non_unique=0)
        OR NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='production_product' AND column_name='processing_item_id' AND is_nullable='YES') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing production provenance';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='production_record' AND index_name='uk_package_product' GROUP BY index_name
        HAVING MAX(non_unique)=0 AND GROUP_CONCAT(column_name ORDER BY seq_in_index)='design_package_id,product_id')
        OR NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='production_product' AND column_name='print_file_id' AND is_nullable='NO') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing original production constraints';
    END IF;
END//
DELIMITER ;
CALL verify_processing_application();
DROP PROCEDURE verify_processing_application;


-- 仅在隔离验收库中执行。模拟重复草稿、重复版本及两条既有医疗记录，结束时回滚。
DROP PROCEDURE IF EXISTS verify_processing_uniqueness;
DELIMITER //
CREATE PROCEDURE verify_processing_uniqueness()
BEGIN
    DECLARE aid BIGINT;
    DECLARE pid BIGINT DEFAULT -1;
    DECLARE duplicate_key BOOLEAN DEFAULT FALSE;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION BEGIN ROLLBACK; RESIGNAL; END;
    SET pid = -CONNECTION_ID();
    START TRANSACTION;
    INSERT INTO design_processing_application(order_id,package_id,revision,status,header_snapshot)
        VALUES(pid,pid,1,'DRAFT',JSON_OBJECT());
    SET aid=LAST_INSERT_ID();
    BEGIN
        DECLARE CONTINUE HANDLER FOR 1062 SET duplicate_key=TRUE;
        INSERT INTO design_processing_application(order_id,package_id,revision,status,header_snapshot)
            VALUES(pid,pid,1,'DRAFT',JSON_OBJECT());
    END;
    IF NOT duplicate_key THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Duplicate package accepted'; END IF;
    INSERT INTO design_processing_application_document(application_id,revision,file_id,template_version,generated_at)
        VALUES(aid,1,'qa-one','qa',NOW());
    SET duplicate_key=FALSE;
    BEGIN
        DECLARE CONTINUE HANDLER FOR 1062 SET duplicate_key=TRUE;
        INSERT INTO design_processing_application_document(application_id,revision,file_id,template_version,generated_at)
            VALUES(aid,1,'qa-two','qa',NOW());
    END;
    IF NOT duplicate_key THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Duplicate revision accepted'; END IF;
    INSERT INTO production_record(record_no,order_id,order_type,design_package_id,design_package_code,product_id,production_batch_no,status)
        VALUES(UUID(),pid,1,pid,'QA',1,UUID(),2030),(UUID(),pid,1,pid,'QA',2,UUID(),2030);
    ROLLBACK;
END//
DELIMITER ;
CALL verify_processing_uniqueness();
DROP PROCEDURE verify_processing_uniqueness;
