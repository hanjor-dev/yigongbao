-- 仅用于已装载初始化数据或已升级的隔离 MySQL 8 库。任一断言失败即抛出 SQL 错误。
-- 只在首次创建两个按钮且尚未调整角色时，可在同一连接先 SET @verify_initial_processing_grants=1；
-- 该选项额外检查两种权限各自完整的初始角色集合。日常授权调整后使用默认值 0。
DROP PROCEDURE IF EXISTS verify_processing_application;
DELIMITER //
CREATE PROCEDURE verify_processing_application()
BEGIN
    DECLARE v_design_id BIGINT;
    IF EXISTS (SELECT 1 FROM (
            SELECT 'design_processing_application_item' AS tbl, 'group_key' AS col, 'varchar(64)' AS typ, 'YES' AS nullable
            UNION ALL SELECT 'design_processing_application_item' AS tbl, 'product_category' AS col, 'varchar(32)' AS typ, 'YES' AS nullable
            UNION ALL SELECT 'design_processing_application_item' AS tbl, 'product_category_name' AS col, 'varchar(64)' AS typ, 'YES' AS nullable
            UNION ALL SELECT 'design_processing_application_item' AS tbl, 'product_id' AS col, 'bigint' AS typ, 'YES' AS nullable
            UNION ALL SELECT 'design_processing_application_item' AS tbl, 'product_name' AS col, 'varchar(128)' AS typ, 'YES' AS nullable
            UNION ALL SELECT 'design_processing_application_item' AS tbl, 'spec_id' AS col, 'bigint' AS typ, 'YES' AS nullable
            UNION ALL SELECT 'design_processing_application_item' AS tbl, 'spec_name' AS col, 'varchar(128)' AS typ, 'YES' AS nullable
            UNION ALL SELECT 'design_processing_application_item' AS tbl, 'color_code' AS col, 'varchar(20)' AS typ, 'YES' AS nullable
            UNION ALL SELECT 'design_processing_application_item' AS tbl, 'color_name' AS col, 'varchar(64)' AS typ, 'YES' AS nullable
            UNION ALL SELECT 'design_processing_application_document' AS tbl, 'source' AS col, 'varchar(16)' AS typ, 'NO' AS nullable
            UNION ALL SELECT 'design_processing_application_document' AS tbl, 'confirmed_at' AS col, 'datetime' AS typ, 'YES' AS nullable
            UNION ALL SELECT 'design_processing_application_document' AS tbl, 'operator_name' AS col, 'varchar(100)' AS typ, 'YES' AS nullable
        ) expected LEFT JOIN information_schema.columns c ON c.table_schema=DATABASE()
            AND c.table_name=expected.tbl AND c.column_name=expected.col
        WHERE c.column_name IS NULL OR c.column_type<>expected.typ OR c.is_nullable<>expected.nullable
            OR (expected.col='source' AND NOT (c.column_default <=> 'GENERATED'))) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Processing catalog or file history schema mismatch';
    END IF;
    IF (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name IN ('design_instruction','design_drawing') AND column_name='source_stale'
        AND data_type='tinyint' AND is_nullable='NO' AND column_default='0') <> 2 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Expected design document source_stale TINYINT NOT NULL DEFAULT 0';
    END IF;
    IF (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()
        AND table_name IN ('design_processing_application','design_processing_application_item',
                           'design_processing_application_document')) <> 3 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing processing application tables';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='production_record' AND index_name='uk_production_processing_application'
        GROUP BY index_name HAVING COUNT(*)=1 AND MAX(column_name)='processing_application_id' AND MAX(non_unique)=0)
        OR NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='production_product' AND index_name='idx_production_processing_item'
        GROUP BY index_name HAVING COUNT(*)=1 AND MAX(column_name)='processing_item_id' AND MAX(non_unique)=1)
        OR (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
        AND ((table_name='production_record' AND column_name='processing_application_id')
          OR (table_name='production_product' AND column_name='processing_item_id'))
        AND column_type='bigint' AND is_nullable='YES') <> 2 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing production provenance';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='production_record' AND index_name='uk_package_product' GROUP BY index_name
        HAVING COUNT(*)=2 AND MAX(non_unique)=0 AND GROUP_CONCAT(column_name ORDER BY seq_in_index)='design_package_id,product_id')
        OR NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='production_record' AND column_name='product_id' AND column_type='bigint' AND is_nullable='YES') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected production_record.product_id or uk_package_product definition';
    END IF;
    -- 依 sql/ddl.sql 验证字段定义。旧库补齐来源及恢复约束的方法见 11 月 25 日迁移文件头。
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='production_product' AND column_name='print_file_id' AND column_type='bigint' AND is_nullable='NO') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Expected production_product.print_file_id BIGINT NOT NULL; see 2026-11-25-processing-application.sql';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM sys_dict d JOIN sys_dict parent ON parent.id=d.parent_id
        WHERE d.dict_code='10.22' AND d.dict_name='加工申请单' AND d.level=2 AND d.is_deleted=0 AND d.status=1
        AND parent.dict_code='10' AND parent.parent_id=0 AND parent.level=1 AND parent.is_deleted=0 AND parent.status=1)
        OR NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='design.package.auxiliary_extensions'
        AND config_type='string' AND status=1 AND is_deleted=0) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing processing dictionary or configuration';
    END IF;
    SET v_design_id=(SELECT id FROM sys_resource WHERE BINARY resource_code='Design'
        AND resource_type=2 AND is_deleted=0 AND status=1);
    IF (SELECT COUNT(*) FROM sys_resource WHERE parent_id=v_design_id AND resource_type=3 AND status IN (0,1) AND is_deleted=0
        AND (COALESCE(@verify_initial_processing_grants,0)<>1 OR status=1)
        AND BINARY resource_code IN ('design:PrintInfo','design:DocumentPreview',
            'design:ProcessingApplicationEdit','design:ProcessingApplicationView')) <> 4 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected Design permission tree';
    END IF;
    IF COALESCE(@verify_initial_processing_grants,0)=1 AND EXISTS (
        SELECT 1 FROM (
            SELECT CASE WHEN r.resource_code IN ('design:PrintInfo','design:ProcessingApplicationEdit')
                        THEN 'edit' ELSE 'view' END AS action_name, rr.role_id
            FROM sys_resource r JOIN sys_role_resource rr ON rr.resource_id=r.id
            WHERE r.parent_id=v_design_id AND r.is_deleted=0
              AND r.resource_code IN ('design:PrintInfo','design:DocumentPreview',
                                      'design:ProcessingApplicationEdit','design:ProcessingApplicationView')
            GROUP BY action_name, rr.role_id HAVING COUNT(DISTINCT r.id) <> 2
        ) unmatched_roles
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='New processing buttons do not match their initial source roles';
    END IF;
END//
DELIMITER ;
CALL verify_processing_application();
DROP PROCEDURE verify_processing_application;


-- 模拟重复草稿、重复版本、非医疗重复建卡及医疗按包/产品建卡，结束时回滚。
DROP PROCEDURE IF EXISTS verify_processing_uniqueness;
DELIMITER //
CREATE PROCEDURE verify_processing_uniqueness()
BEGIN
    DECLARE aid BIGINT;
    DECLARE pid BIGINT DEFAULT -1;
    DECLARE duplicate_key BOOLEAN DEFAULT FALSE;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION BEGIN ROLLBACK; RESIGNAL; END;
    SET pid = -CAST(CONNECTION_ID() AS SIGNED);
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
    SET duplicate_key=FALSE;
    BEGIN
        DECLARE CONTINUE HANDLER FOR 1062 SET duplicate_key=TRUE;
        INSERT INTO production_record(record_no,order_id,order_type,design_package_id,design_package_code,product_id,production_batch_no,status)
            VALUES(UUID(),pid,1,pid,'QA',1,UUID(),2030);
    END;
    IF NOT duplicate_key THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Duplicate medical package/product accepted'; END IF;
    INSERT INTO production_record(record_no,order_id,order_type,design_package_id,design_package_code,processing_application_id,production_batch_no,status)
        VALUES(UUID(),pid,2,pid,'QA',aid,UUID(),2030);
    SET duplicate_key=FALSE;
    BEGIN
        DECLARE CONTINUE HANDLER FOR 1062 SET duplicate_key=TRUE;
        INSERT INTO production_record(record_no,order_id,order_type,design_package_id,design_package_code,processing_application_id,production_batch_no,status)
            VALUES(UUID(),pid,2,pid,'QA',aid,UUID(),2030);
    END;
    IF NOT duplicate_key THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Duplicate production card for one application accepted'; END IF;
    ROLLBACK;
END//
DELIMITER ;
CALL verify_processing_uniqueness();
DROP PROCEDURE verify_processing_uniqueness;
