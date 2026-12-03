-- 设计阶段医疗/非医疗分流，MySQL 8。选择目标数据库，用支持 DELIMITER 的客户端串行执行整份文件，遇错停止。
-- 分支由打印资料、加工申请与已有生产卡关联确定。原始包和追加包均无需标记类型。
-- 已运行当前业务版本的库执行这一个文件。仅当下列历史基线缺失时，先核对并执行对应已发布脚本：
--   医疗按包/产品建卡的 product_id 与 uk_package_product：sql/migration-online-schema-2026-07-16.sql。
--   订单虚拟号：sql/migration-order-public-code-all-20260908.sql。
--   追加批次：yigongbao-parent/sql/migration/2026-10-10-design-append-batch.sql。
-- 全新库用 sql/ddl.sql、sql/init.sql。存量库禁止重跑这两个初始化文件。
--
-- 生产件的 print_file_id 取 design_package_file.id，基线来自 sql/ddl.sql 和 sql/ddl-prod.sql。
-- 两份 DDL 均定义为有符号 BIGINT NOT NULL。旧库缺列、类型不一致或允许 NULL 时，先核对
-- SHOW CREATE TABLE production_product。若缺列，可在维护窗口先补 BIGINT NULL 再核对历史件；
-- 若类型不符，应先核实已有值均能无损转换为有符号 BIGINT，并核对对应包内文件。
-- 允许 NULL 的库即使当前无空值，也须恢复字段约束。以下只读查询覆盖全部生产件，包含逻辑删除行：
-- SELECT p.id, p.production_record_id, r.design_package_id FROM production_product p
-- LEFT JOIN production_record r ON r.id=p.production_record_id WHERE p.print_file_id IS NULL;
-- 对每件缺失来源的产品，根据其流转卡、原始生产资料与所属包核实实际 design_package_file.id，
-- 逐件补齐已确认的来源；同一模型打印多份时，各件可引用同一个文件行。无法确定来源时保留原记录并暂停升级。
-- 核对完毕且 SELECT COUNT(*) FROM production_product WHERE print_file_id IS NULL 返回 0 后执行：
-- ALTER TABLE production_product MODIFY COLUMN print_file_id BIGINT NOT NULL COMMENT '打印文件ID';
-- 然后重跑本入口。7 月 16 日结构迁移不处理此列。
-- MySQL DDL 单条提交，结构变更失败可排除冲突后重跑。授权、字典、配置及草稿升级在最后一次事务中提交。
-- 本脚本不生成历史生产卡。应用上线前可用 sql/report-processing-application-orders.sql 只读盘点。
SET NAMES utf8mb4;
DROP PROCEDURE IF EXISTS ygb_migrate_processing_application;
DELIMITER //
CREATE PROCEDURE ygb_migrate_processing_application()
BEGIN
    DECLARE v_design_id, v_source_id, v_target_id, v_file_type_id BIGINT;
    DECLARE v_action INT DEFAULT 1;
    DECLARE v_source_code, v_target_code, v_label VARCHAR(64) CHARACTER SET utf8mb4;
    DECLARE v_error VARCHAR(128) CHARACTER SET utf8mb4;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION BEGIN ROLLBACK; RESIGNAL; END;

    -- 这些是已发布业务约束。缺失时先完成相应历史升级，避免在有数据的库上猜测回填方式。
    IF NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='production_record' AND index_name='uk_package_product' GROUP BY index_name
        HAVING COUNT(*)=2 AND MAX(non_unique)=0
           AND GROUP_CONCAT(column_name ORDER BY seq_in_index)='design_package_id,product_id')
        OR NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='production_record' AND column_name='product_id' AND column_type='bigint' AND is_nullable='YES') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Check production_record.product_id and uk_package_product against sql/migration-online-schema-2026-07-16.sql';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='production_product' AND column_name='print_file_id' AND column_type='bigint') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Expected production_product.print_file_id signed BIGINT; see baseline repair notes in this script';
    ELSEIF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='production_product' AND column_name='print_file_id' AND is_nullable='YES') THEN
        IF EXISTS (SELECT 1 FROM production_product WHERE print_file_id IS NULL) THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Historical print_file_id is NULL; verify each package file before restoring NOT NULL (see script header)';
        END IF;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='production_product.print_file_id allows NULL; restore BIGINT NOT NULL after review (see script header)';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='order_main' AND column_name='public_order_code' AND column_type='varchar(12)' AND is_nullable='NO') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Expected order_main.public_order_code; check sql/migration-order-public-code-all-20260908.sql';
    END IF;
    IF (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name IN ('design_package','production_record') AND column_name='batch_id'
        AND column_type='bigint' AND is_nullable='YES') <> 2
        OR (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_package_batch' AND column_name IN ('id','order_id','batch_no','batch_type','status',
            'source_order_status','created_by','create_time','update_time','completed_time','version','create_by','update_by','is_deleted')) <> 14 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing design batch schema; apply 2026-10-10-design-append-batch.sql first';
    END IF;
    IF (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND engine='InnoDB'
        AND table_name IN ('sys_config','sys_dict','sys_resource','sys_role_resource','production_record','production_product')) <> 6 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Processing migration requires InnoDB for configuration, permissions and production tables';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_instruction' AND column_name='source_stale') THEN
        ALTER TABLE design_instruction ADD COLUMN source_stale TINYINT NOT NULL DEFAULT 0 COMMENT '生成文件后源资料是否已变化';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_drawing' AND column_name='source_stale') THEN
        ALTER TABLE design_drawing ADD COLUMN source_stale TINYINT NOT NULL DEFAULT 0 COMMENT '生成文件后源资料是否已变化';
    END IF;
    IF (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name IN ('design_instruction','design_drawing') AND column_name='source_stale'
        AND data_type='tinyint' AND is_nullable='NO' AND column_default='0') <> 2 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Expected design document source_stale TINYINT NOT NULL DEFAULT 0';
    END IF;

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

    -- 兼容已安装旧版加工申请的库。既有文件视为系统版本，旧明细的产品选择保持为空。
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_item' AND column_name='group_key') THEN
        ALTER TABLE design_processing_application_item ADD COLUMN group_key VARCHAR(64) NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_item' AND column_name='product_category') THEN
        ALTER TABLE design_processing_application_item ADD COLUMN product_category VARCHAR(32) NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_item' AND column_name='product_category_name') THEN
        ALTER TABLE design_processing_application_item ADD COLUMN product_category_name VARCHAR(64) NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_item' AND column_name='product_id') THEN
        ALTER TABLE design_processing_application_item ADD COLUMN product_id BIGINT NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_item' AND column_name='product_name') THEN
        ALTER TABLE design_processing_application_item ADD COLUMN product_name VARCHAR(128) NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_item' AND column_name='spec_id') THEN
        ALTER TABLE design_processing_application_item ADD COLUMN spec_id BIGINT NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_item' AND column_name='spec_name') THEN
        ALTER TABLE design_processing_application_item ADD COLUMN spec_name VARCHAR(128) NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_item' AND column_name='color_code') THEN
        ALTER TABLE design_processing_application_item ADD COLUMN color_code VARCHAR(20) NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_item' AND column_name='color_name') THEN
        ALTER TABLE design_processing_application_item ADD COLUMN color_name VARCHAR(64) NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_document' AND column_name='source') THEN
        ALTER TABLE design_processing_application_document ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT 'GENERATED';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_document' AND column_name='operator_name') THEN
        ALTER TABLE design_processing_application_document ADD COLUMN operator_name VARCHAR(100) NULL;
    END IF;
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
            UNION ALL SELECT 'design_processing_application_document' AS tbl, 'operator_name' AS col, 'varchar(100)' AS typ, 'YES' AS nullable
        ) expected LEFT JOIN information_schema.columns c ON c.table_schema=DATABASE()
            AND c.table_name=expected.tbl AND c.column_name=expected.col
        WHERE c.column_name IS NULL OR c.column_type<>expected.typ OR c.is_nullable<>expected.nullable
            OR (expected.col='source' AND NOT (c.column_default <=> 'GENERATED'))) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Processing catalog or file history schema mismatch';
    END IF;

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
        GROUP BY index_name HAVING COUNT(*)=1 AND MAX(non_unique)=0 AND GROUP_CONCAT(column_name ORDER BY seq_in_index)='package_id')
        OR NOT EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()
        AND table_name='design_processing_application_document' AND index_name='uk_processing_document_version'
        GROUP BY index_name HAVING COUNT(*)=2 AND MAX(non_unique)=0 AND GROUP_CONCAT(column_name ORDER BY seq_in_index)='application_id,revision') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Processing application uniqueness mismatch';
    END IF;

    -- 三张申请表共同使用自增主键、逻辑删除与审计字段。
    IF (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND engine='InnoDB'
        AND table_name IN ('design_processing_application','design_processing_application_item','design_processing_application_document')) <> 3
        OR (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name IN ('design_processing_application','design_processing_application_item','design_processing_application_document')
        AND ((column_name='id' AND column_type='bigint' AND extra='auto_increment' AND is_nullable='NO')
          OR (column_name IN ('create_by','update_by') AND column_type='bigint' AND is_nullable='YES')
          OR (column_name IN ('create_time','update_time') AND column_type='datetime' AND is_nullable='NO'
              AND UPPER(column_default)='CURRENT_TIMESTAMP'
              AND (column_name='create_time' OR LOWER(extra) LIKE '%on update current_timestamp%'))
          OR (column_name='is_deleted' AND column_type='tinyint' AND is_nullable='NO' AND column_default='0'))) <> 18
        OR (SELECT COUNT(*) FROM (
            SELECT table_name FROM information_schema.statistics WHERE table_schema=DATABASE() AND index_name='PRIMARY'
            AND table_name IN ('design_processing_application','design_processing_application_item','design_processing_application_document')
            GROUP BY table_name HAVING COUNT(*)=1 AND MAX(column_name)='id'
        ) AS expected_primary) <> 3 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Processing application table engine, primary key or audit column mismatch';
    END IF;
    IF (SELECT COUNT(*) FROM (
        SELECT table_name, index_name FROM information_schema.statistics WHERE table_schema=DATABASE() AND non_unique=1
        AND ((table_name='design_processing_application' AND index_name='idx_processing_order')
          OR (table_name='design_processing_application_item' AND index_name IN ('idx_processing_item_order','idx_processing_item_file')))
        GROUP BY table_name,index_name
        HAVING (index_name='idx_processing_order' AND COUNT(*)=1 AND MAX(column_name)='order_id')
          OR (index_name='idx_processing_item_order' AND COUNT(*)=2 AND GROUP_CONCAT(column_name ORDER BY seq_in_index)='application_id,sort_order')
          OR (index_name='idx_processing_item_file' AND COUNT(*)=1 AND MAX(column_name)='package_file_id')
    ) AS expected_indexes) <> 3 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Processing application lookup index mismatch';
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
    IF EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='production_product' AND column_name='file_name' AND column_type='varchar(255)' AND is_nullable='YES' AND column_default IS NULL AND extra='') THEN
        ALTER TABLE production_product MODIFY file_name VARCHAR(256) NULL COMMENT '打印文件名';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
        AND table_name='production_product' AND column_name='file_name' AND column_type='varchar(256)' AND is_nullable='YES') THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected production_product.file_name definition';
    END IF;

    START TRANSACTION;
    SET v_file_type_id = (SELECT id FROM sys_dict WHERE dict_code='10' AND parent_id=0 AND level=1
        AND status=1 AND is_deleted=0 FOR UPDATE);
    IF v_file_type_id IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing enabled file type dictionary root 10';
    END IF;
    IF EXISTS (SELECT 1 FROM sys_dict WHERE dict_code='10.22' AND is_deleted=0) THEN
        IF NOT EXISTS (SELECT 1 FROM sys_dict WHERE dict_code='10.22' AND parent_id=v_file_type_id
            AND dict_name='加工申请单' AND level=2 AND status=1 AND is_deleted=0) THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Conflicting file type dictionary 10.22';
        END IF;
    ELSE
        IF EXISTS (SELECT 1 FROM sys_dict WHERE dict_code='10.22') THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='File type dictionary 10.22 was deleted; review before restoring';
        END IF;
        INSERT INTO sys_dict (parent_id,dict_code,dict_name,level,sort,status)
        VALUES (v_file_type_id,'10.22','加工申请单',2,22,1);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='design.package.auxiliary_extensions'
        AND is_deleted=0 AND status=1 AND config_type='string') THEN
        IF EXISTS (SELECT 1 FROM sys_config WHERE config_key='design.package.auxiliary_extensions') THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Check deleted, disabled or incompatible design.package.auxiliary_extensions';
        END IF;
        INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc,
                                is_system, is_public, sort, status)
        VALUES ('design.package.auxiliary_extensions', '加工包辅助文件扩展名',
                '.pdf,.txt,.md,.doc,.docx,.xls,.xlsx,.csv,.jpg,.jpeg,.png,.gif,.bmp,.tif,.tiff,.webp,.json,.xml,.mtl',
                'string', 'file', '允许随包上传但不要求填写加工明细的文件类型，逗号分隔', 0, 0, 8, 1);
    END IF;

    -- PC 的展示分组无独立权限。两个真实按钮逐一按资源编码定位，兼容各库不同的资源 ID。
    SET v_design_id = (SELECT id FROM sys_resource WHERE BINARY resource_code='Design' AND resource_type=2
        AND status=1 AND is_deleted=0 FOR UPDATE);
    IF v_design_id IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing enabled Design menu (resource_type=2)';
    END IF;
    WHILE v_action <= 2 DO
        IF v_action=1 THEN
            SET v_source_code='design:PrintInfo', v_target_code='design:ProcessingApplicationEdit', v_label='填写加工申请单';
        ELSE
            SET v_source_code='design:DocumentPreview', v_target_code='design:ProcessingApplicationView', v_label='查看加工申请单';
        END IF;
        SET v_source_id = (SELECT id FROM sys_resource WHERE BINARY resource_code=BINARY v_source_code
            AND parent_id=v_design_id AND resource_type=3 AND status IN (0,1) AND is_deleted=0 FOR SHARE);
        IF v_source_id IS NULL THEN
            SET v_error=CONCAT('Expected source button under Design: ', v_source_code);
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT=v_error;
        END IF;
        SET v_target_id = (SELECT id FROM sys_resource WHERE BINARY resource_code=BINARY v_target_code
            AND is_deleted=0 FOR UPDATE);
        IF v_target_id IS NULL THEN
            IF NOT EXISTS (SELECT 1 FROM sys_resource WHERE id=v_source_id AND status=1) THEN
                SET v_error=CONCAT('Initial grants require an enabled source button: ', v_source_code);
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT=v_error;
            END IF;
            IF EXISTS (SELECT 1 FROM sys_resource WHERE BINARY resource_code=BINARY v_target_code) THEN
                SET v_error=CONCAT('Deleted button requires explicit restoration: ', v_target_code);
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT=v_error;
            END IF;
            INSERT INTO sys_resource (parent_id,resource_name,resource_code,resource_type,sort,visible,status)
            SELECT v_design_id,v_label,v_target_code,3,COALESCE(sort,0)+10,1,1 FROM sys_resource WHERE id=v_source_id;
            SET v_target_id=LAST_INSERT_ID();
            -- 首次创建时继承角色。以后保留管理员对源或目标按钮的启停，以及独立的增授权和撤权。
            INSERT INTO sys_role_resource (role_id,resource_id)
            SELECT role_id,v_target_id FROM sys_role_resource WHERE resource_id=v_source_id;
        ELSEIF NOT EXISTS (SELECT 1 FROM sys_resource WHERE id=v_target_id AND parent_id=v_design_id
            AND resource_type=3 AND status IN (0,1)) THEN
            SET v_error=CONCAT('Expected target button under Design: ', v_target_code);
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT=v_error;
        END IF;
        SET v_action=v_action+1;
    END WHILE;

    -- 只让仍指向第一版模板预览的草稿重新生成。保留所有历史文件与归档引用。
    UPDATE design_processing_application a
    JOIN design_processing_application_document current_doc
      ON current_doc.application_id=a.id AND current_doc.revision=a.revision AND current_doc.is_deleted=0
    JOIN (SELECT application_id, MAX(revision) AS last_revision FROM design_processing_application_document
          GROUP BY application_id) history ON history.application_id=a.id
    SET a.revision=history.last_revision+1
    WHERE a.status='DRAFT' AND a.is_deleted=0 AND current_doc.template_version='1';
    COMMIT;
END//
DELIMITER ;
CALL ygb_migrate_processing_application();
DROP PROCEDURE ygb_migrate_processing_application;
