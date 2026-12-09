-- ============================================================
-- 设计信息大屏数据库迁移脚本
-- 创建日期: 2026-12-07
-- 说明:
--   1. 新建 3 张大屏专属表（不改动 order_main / sys_user 等现有业务表）
--   2. 在 sys_dict 补充文件业务类型 10.23（大屏教学视频）
--   3. 在 sys_config 补充大屏运行与视频上传配置
-- ============================================================

-- 1. 设计师出错信息记录表
CREATE TABLE IF NOT EXISTS design_screen_error_record (
    id                  BIGINT          NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    occur_time          DATETIME        NOT NULL COMMENT '发生时间',
    occur_month         CHAR(7)         NOT NULL COMMENT '发生月份（格式：yyyy-MM，冗余字段用于按月高速查询）',

    -- 关联设计师与订单（支持选单带出，也支持纯手工填写）
    designer_id         BIGINT          DEFAULT NULL COMMENT '设计师ID（关联sys_user.id，可空）',
    designer_name       VARCHAR(64)     NOT NULL COMMENT '设计师姓名',
    order_id            BIGINT          DEFAULT NULL COMMENT '订单ID（关联order_main.id，可空）',
    order_code          VARCHAR(64)     DEFAULT NULL COMMENT '订单号',
    project_id          BIGINT          DEFAULT NULL COMMENT '重建项目ID（关联rebuild_project.id，可空）',
    project_name        VARCHAR(200)    DEFAULT NULL COMMENT '项目名称',
    patient_name        VARCHAR(100)    DEFAULT NULL COMMENT '患者姓名',

    -- 错误详情与处理
    error_type          VARCHAR(64)     NOT NULL COMMENT '错误类型（如：尺寸偏差、解剖结构遗漏、图纸错误、指令单错误等）',
    error_desc          VARCHAR(1000)   NOT NULL COMMENT '犯错情况描述',
    error_level         VARCHAR(32)     NOT NULL COMMENT '错误等级（如：轻微、一般、严重、重大）',
    deduct_points       DECIMAL(6,2)    NOT NULL DEFAULT 0.00 COMMENT '扣分（统一存正数如 3.00；导入时若填负数自动取绝对值，前端展示可加负号）',
    handle_method       VARCHAR(500)    DEFAULT NULL COMMENT '处理方式',
    recorder_id         BIGINT          DEFAULT NULL COMMENT '记录人ID（关联sys_user.id）',
    recorder_name       VARCHAR(64)     NOT NULL COMMENT '记录人姓名',
    impact_assessment   VARCHAR(500)    DEFAULT NULL COMMENT '影响评估',

    -- 展示控制
    sort_order          INT             NOT NULL DEFAULT 0 COMMENT '手工排序号（越小越靠前，默认0按发生时间倒序）',
    visible_on_screen   TINYINT         NOT NULL DEFAULT 1 COMMENT '是否在大屏显示（0=隐藏，1=显示）',

    -- 通用字段（BaseEntity）
    create_time         DATETIME        DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time         DATETIME        DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    create_by           BIGINT          DEFAULT NULL COMMENT '创建人ID',
    update_by           BIGINT          DEFAULT NULL COMMENT '更新人ID',
    is_deleted          TINYINT         NOT NULL DEFAULT 0 COMMENT '是否删除（0=否，1=是）',

    PRIMARY KEY (id),
    KEY idx_dser_month_visible (occur_month, visible_on_screen, is_deleted),
    KEY idx_dser_designer_month (designer_id, occur_month),
    KEY idx_dser_order_code (order_code),
    KEY idx_dser_occur_time (occur_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='设计大屏-设计师出错信息记录表';

-- 2. 大屏底部轮播信息表
CREATE TABLE IF NOT EXISTS design_screen_notice (
    id                  BIGINT          NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    category            VARCHAR(32)     NOT NULL COMMENT '信息分类：NOTICE-部门通知，TRAINING-培训安排，REGULATION-行业新规/医疗器械规范，KNOWLEDGE-设计小知识，OTHER-其他',
    title               VARCHAR(200)    NOT NULL COMMENT '标题',
    content             VARCHAR(1000)   NOT NULL COMMENT '轮播展示内容',
    is_top              TINYINT         NOT NULL DEFAULT 0 COMMENT '是否置顶（0=否，1=是）',
    sort_order          INT             NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    start_time          DATETIME        DEFAULT NULL COMMENT '生效开始时间（为空表示立即生效）',
    end_time            DATETIME        DEFAULT NULL COMMENT '生效结束时间（为空表示长期有效）',
    status              TINYINT         NOT NULL DEFAULT 1 COMMENT '状态（0=停用/下架，1=启用/上架）',

    -- 通用字段（BaseEntity）
    create_time         DATETIME        DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time         DATETIME        DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    create_by           BIGINT          DEFAULT NULL COMMENT '创建人ID',
    update_by           BIGINT          DEFAULT NULL COMMENT '更新人ID',
    is_deleted          TINYINT         NOT NULL DEFAULT 0 COMMENT '是否删除（0=否，1=是）',

    PRIMARY KEY (id),
    KEY idx_dsn_status_time (status, is_deleted, start_time, end_time),
    KEY idx_dsn_category (category),
    KEY idx_dsn_sort (is_top DESC, sort_order ASC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='设计大屏-底部轮播信息表';

-- 3. 大屏教学视频投放表
CREATE TABLE IF NOT EXISTS design_screen_video (
    id                  BIGINT          NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    title               VARCHAR(200)    NOT NULL COMMENT '视频标题',
    description         VARCHAR(500)    DEFAULT NULL COMMENT '视频简介',
    source_type         TINYINT         NOT NULL DEFAULT 1 COMMENT '视频来源：1-平台上传文件，2-外部视频URL',
    file_id             VARCHAR(64)     DEFAULT NULL COMMENT '关联文件ID（file_detail.id，source_type=1时必填）',
    video_url           VARCHAR(1000)   NOT NULL COMMENT '视频永久播放地址',
    cover_url           VARCHAR(1000)   DEFAULT NULL COMMENT '封面图地址（可选）',
    duration_seconds    INT             DEFAULT NULL COMMENT '视频时长（秒，可选）',
    sort_order          INT             NOT NULL DEFAULT 0 COMMENT '播放顺序（升序）',
    status              TINYINT         NOT NULL DEFAULT 1 COMMENT '状态（0=停用，1=启用投放）',

    -- 通用字段（BaseEntity）
    create_time         DATETIME        DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time         DATETIME        DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    create_by           BIGINT          DEFAULT NULL COMMENT '创建人ID',
    update_by           BIGINT          DEFAULT NULL COMMENT '更新人ID',
    is_deleted          TINYINT         NOT NULL DEFAULT 0 COMMENT '是否删除（0=否，1=是）',

    PRIMARY KEY (id),
    KEY idx_dsv_status_sort (status, is_deleted, sort_order ASC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='设计大屏-教学视频投放表';

-- 4. 文件业务类型字典补充（sys_dict）：10.23 大屏教学视频
INSERT INTO sys_dict (parent_id, dict_code, dict_name, dict_value, level, sort, status)
SELECT 50, '10.23', '大屏教学视频', 'design.screen.video', 2, 23, 1
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict WHERE dict_code = '10.23' AND is_deleted = 0
);

-- 5. 系统配置表补充（sys_config）：大屏运行参数与视频上传限制
INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.overdue_warn_ratio', '设计大屏延期预警耗时比例', '0.8', 'number', 'design_screen', '0.8=达到80%预计设计耗时即预警，1.0=超过100%预警', 1, 1, 1, 1
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_config WHERE config_key = 'design.screen.overdue_warn_ratio' AND is_deleted = 0
);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.default_estimated_hours', '项目未配耗时时的默认兜底小时', '24', 'number', 'design_screen', '订单明细未配置预计耗时时的默认阈值（小时），0表示不预警', 1, 1, 2, 1
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_config WHERE config_key = 'design.screen.default_estimated_hours' AND is_deleted = 0
);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.online_ttl_seconds', '设计师在线状态判定时长(秒)', '600', 'number', 'design_screen', 'Redis活跃心跳TTL，默认10分钟内有操作或心跳视为在线', 1, 1, 3, 1
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_config WHERE config_key = 'design.screen.online_ttl_seconds' AND is_deleted = 0
);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.refresh_interval_seconds', '大屏实时数据刷新间隔(秒)', '30', 'number', 'design_screen', '前端大屏轮询实时数据接口的默认间隔', 1, 1, 4, 1
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_config WHERE config_key = 'design.screen.refresh_interval_seconds' AND is_deleted = 0
);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.video.allowed_extensions', '大屏教学视频允许格式', 'mp4,webm', 'string', 'file', '大屏教学视频上传允许的文件扩展名（逗号分隔）', 1, 1, 5, 1
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_config WHERE config_key = 'design.screen.video.allowed_extensions' AND is_deleted = 0
);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.video.max_size_mb', '大屏教学视频单文件上限(MB)', '500', 'number', 'file', '大屏教学视频单文件最大上传大小（MB）', 1, 1, 6, 1
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_config WHERE config_key = 'design.screen.video.max_size_mb' AND is_deleted = 0
);

-- 6. 菜单资源补充（sys_resource）：模块管理(parent_id=4) -> 设计大屏管理
INSERT INTO sys_resource (parent_id, resource_name, resource_code, resource_type, icon, path, component, sort, visible, status)
SELECT 4, '设计大屏管理', 'DesignScreenManage', 2, '&#xe62e;', '/designScreenManage', 'business/designScreenManage.vue', 10, 1, 1
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_resource WHERE resource_code = 'DesignScreenManage' AND is_deleted = 0
);

-- 若此前已在业务运营(parent_id=2)下创建，幂等迁移至模块管理(parent_id=4)
UPDATE sys_resource
SET parent_id = 4, sort = 10, icon = '&#xe62e;'
WHERE resource_code = 'DesignScreenManage' AND is_deleted = 0;

-- 7. 角色授权（sys_role_resource）：授予 超级管理员(1)、设计管理员(5)、公司管理员(11)
INSERT INTO sys_role_resource (role_id, resource_id)
SELECT r.role_id, res.id
FROM (SELECT 1 AS role_id UNION ALL SELECT 5 UNION ALL SELECT 11) r
JOIN sys_resource res ON res.resource_code = 'DesignScreenManage' AND res.is_deleted = 0
WHERE NOT EXISTS (
    SELECT 1 FROM sys_role_resource rr WHERE rr.role_id = r.role_id AND rr.resource_id = res.id
);
