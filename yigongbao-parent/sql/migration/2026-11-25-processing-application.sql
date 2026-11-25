-- 先应用现有生产卡产品唯一键迁移及 2026-10-10-design-append-batch.sql。
-- 仅新增加工申请结构及来源字段，不创建或重放历史订单的生产卡。
CREATE TABLE IF NOT EXISTS design_processing_application (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    package_id BIGINT NOT NULL,
    revision INT NOT NULL,
    status VARCHAR(16) NOT NULL,
    delivery_time DATETIME NULL,
    processing_requirements TEXT,
    postal_address TEXT,
    header_snapshot JSON NOT NULL,
    archived_document_id BIGINT NULL,
    archived_at DATETIME NULL,
    create_by BIGINT NULL,
    update_by BIGINT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted TINYINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_processing_package (package_id),
    KEY idx_processing_order (order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='包级加工申请';

CREATE TABLE IF NOT EXISTS design_processing_application_item (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    application_id BIGINT NOT NULL,
    sort_order INT NOT NULL,
    package_file_id BIGINT NULL,
    file_name VARCHAR(256),
    material_code VARCHAR(32),
    material_name VARCHAR(64),
    quantity INT NULL,
    remark VARCHAR(500),
    create_by BIGINT NULL,
    update_by BIGINT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted TINYINT NOT NULL DEFAULT 0,
    KEY idx_processing_item_order (application_id, sort_order),
    KEY idx_processing_item_file (package_file_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='加工申请模型明细';

CREATE TABLE IF NOT EXISTS design_processing_application_document (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    application_id BIGINT NOT NULL,
    revision INT NOT NULL,
    file_id VARCHAR(32) NOT NULL,
    template_version VARCHAR(32) NOT NULL,
    generated_at DATETIME NOT NULL,
    create_by BIGINT NULL,
    update_by BIGINT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    is_deleted TINYINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_processing_document_version (application_id, revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='加工申请文档版本';

DROP PROCEDURE IF EXISTS ygb_migrate_processing_application;
DELIMITER //
CREATE PROCEDURE ygb_migrate_processing_application()
BEGIN
    -- CREATE IF NOT EXISTS 可能遇到旧测试版本的同名表；核对业务键和参与交接的列。
    IF EXISTS (
        SELECT 1 FROM (
            SELECT 'design_processing_application' t, 'package_id' c, 'bigint' typ, 'NO' nullable
            UNION ALL SELECT 'design_processing_application','order_id','bigint','NO'
            UNION ALL SELECT 'design_processing_application','status','varchar(16)','NO'
            UNION ALL SELECT 'design_processing_application','delivery_time','datetime','YES'
            UNION ALL SELECT 'design_processing_application','processing_requirements','text','YES'
            UNION ALL SELECT 'design_processing_application','postal_address','text','YES'
            UNION ALL SELECT 'design_processing_application','archived_at','datetime','YES'
            UNION ALL SELECT 'design_processing_application','revision','int','NO'
            UNION ALL SELECT 'design_processing_application','header_snapshot','json','NO'
            UNION ALL SELECT 'design_processing_application','archived_document_id','bigint','YES'
            UNION ALL SELECT 'design_processing_application_item','application_id','bigint','NO'
            UNION ALL SELECT 'design_processing_application_item','package_file_id','bigint','YES'
            UNION ALL SELECT 'design_processing_application_item','sort_order','int','NO'
            UNION ALL SELECT 'design_processing_application_item','material_code','varchar(32)','YES'
            UNION ALL SELECT 'design_processing_application_item','material_name','varchar(64)','YES'
            UNION ALL SELECT 'design_processing_application_item','remark','varchar(500)','YES'
            UNION ALL SELECT 'design_processing_application_item','quantity','int','YES'
            UNION ALL SELECT 'design_processing_application_item','file_name','varchar(256)','YES'
            UNION ALL SELECT 'design_processing_application_document','application_id','bigint','NO'
            UNION ALL SELECT 'design_processing_application_document','template_version','varchar(32)','NO'
            UNION ALL SELECT 'design_processing_application_document','generated_at','datetime','NO'
            UNION ALL SELECT 'design_processing_application_document','revision','int','NO'
            UNION ALL SELECT 'design_processing_application_document','file_id','varchar(32)','NO'
        ) expected LEFT JOIN information_schema.columns c
            ON c.table_schema=DATABASE() AND c.table_name=expected.t AND c.column_name=expected.c
        WHERE c.column_name IS NULL OR c.column_type<>expected.typ OR c.is_nullable<>expected.nullable
    ) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Processing application column definition mismatch';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='design_processing_application' AND index_name='uk_processing_package'
        GROUP BY index_name HAVING MAX(non_unique)=0 AND GROUP_CONCAT(column_name ORDER BY seq_in_index)='package_id')
        OR NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_document' AND index_name='uk_processing_document_version'
        GROUP BY index_name HAVING MAX(non_unique)=0 AND GROUP_CONCAT(column_name ORDER BY seq_in_index)='application_id,revision') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Processing application uniqueness mismatch';
    END IF;
    IF EXISTS (SELECT 1 FROM sys_dict d LEFT JOIN sys_dict parent ON parent.id=d.parent_id
               WHERE d.dict_code='10.22' AND (d.dict_name<>'加工申请单' OR d.is_deleted<>0
                   OR parent.id IS NULL OR parent.dict_code<>'10' OR parent.is_deleted<>0)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='10.22 is reserved by another dictionary entry';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='production_record' AND column_name='processing_application_id') THEN
        ALTER TABLE production_record ADD COLUMN processing_application_id BIGINT NULL;
    ELSEIF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='production_record' AND column_name='processing_application_id' AND column_type='bigint' AND is_nullable='YES') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected production_record.processing_application_id definition';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='production_record' AND index_name='uk_production_processing_application') THEN
        ALTER TABLE production_record ADD UNIQUE KEY uk_production_processing_application (processing_application_id);
    ELSEIF (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='production_record' AND index_name='uk_production_processing_application')<>1
        OR NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='production_record' AND index_name='uk_production_processing_application' AND column_name='processing_application_id' AND non_unique=0) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected uk_production_processing_application definition';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='production_product' AND column_name='processing_item_id') THEN
        ALTER TABLE production_product ADD COLUMN processing_item_id BIGINT NULL;
    ELSEIF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='production_product' AND column_name='processing_item_id' AND column_type='bigint' AND is_nullable='YES') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected production_product.processing_item_id definition';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='production_product' AND index_name='idx_production_processing_item') THEN
        ALTER TABLE production_product ADD KEY idx_production_processing_item (processing_item_id);
    ELSEIF (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='production_product' AND index_name='idx_production_processing_item')<>1
        OR NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='production_product' AND index_name='idx_production_processing_item' AND column_name='processing_item_id' AND non_unique=1) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected idx_production_processing_item definition';
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='production_product' AND column_name='file_name' AND character_maximum_length=255) THEN
        ALTER TABLE production_product MODIFY file_name VARCHAR(256) NULL COMMENT '打印文件名';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='production_product' AND column_name='file_name' AND column_type='varchar(256)') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected production_product.file_name definition';
    END IF;
END//
DELIMITER ;
CALL ygb_migrate_processing_application();
DROP PROCEDURE ygb_migrate_processing_application;

START TRANSACTION;
INSERT INTO sys_dict (parent_id,dict_code,dict_name,level,sort,status)
SELECT parent.id,'10.22','加工申请单',2,22,1 FROM sys_dict parent
WHERE parent.dict_code='10' AND parent.is_deleted=0
  AND NOT EXISTS (SELECT 1 FROM sys_dict WHERE dict_code='10.22');

INSERT INTO sys_resource (parent_id,resource_name,resource_code,resource_type,sort,visible,status)
SELECT src.parent_id,m.label,m.code,3,src.sort+10,1,1 FROM sys_resource src
JOIN (SELECT 'design:PrintInfo' old_code, '填写加工申请单' label, 'design:ProcessingApplicationEdit' code
      UNION ALL SELECT 'design:DocumentPreview','查看加工申请单','design:ProcessingApplicationView') m
  ON m.old_code=src.resource_code
WHERE src.is_deleted=0 AND NOT EXISTS (SELECT 1 FROM sys_resource existing
    WHERE existing.resource_code=m.code AND existing.is_deleted=0);

INSERT INTO sys_role_resource (role_id,resource_id)
SELECT rr.role_id,dest.id FROM sys_role_resource rr
JOIN sys_resource src ON src.id=rr.resource_id AND src.is_deleted=0
JOIN sys_resource dest ON dest.is_deleted=0 AND
    ((src.resource_code='design:PrintInfo' AND dest.resource_code='design:ProcessingApplicationEdit')
      OR (src.resource_code='design:DocumentPreview' AND dest.resource_code='design:ProcessingApplicationView'))
WHERE NOT EXISTS (SELECT 1 FROM sys_role_resource existing WHERE existing.role_id=rr.role_id AND existing.resource_id=dest.id);
COMMIT;
