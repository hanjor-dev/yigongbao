-- MySQL 8，设计信息大屏增量脚本（幂等可重复执行；不改动 order_main / sys_user 等任何已有业务表结构）。
-- 包含：
--   1. 新建 3 张大屏表：design_screen_schedule、design_screen_notice、design_screen_video
--   2. sys_dict 补充文件业务类型 10.23（大屏教学视频）
--   3. sys_config 补充 6 项大屏运行参数与视频上传限制
--   4. sys_resource 在「模块管理」下新增「设计大屏管理」菜单，并授权 admin / designer-manager / company-admin
SET NAMES utf8mb4;

-- ============================================================
-- 一、新建大屏业务表（3 张）
-- ============================================================

CREATE TABLE IF NOT EXISTS design_screen_schedule (
    id                  BIGINT          NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    schedule_date       DATE            DEFAULT NULL COMMENT '安排日期（为空表示每日固定安排）',
    schedule_time       VARCHAR(16)     NOT NULL COMMENT '时间（如 08:30 或 09:00-10:30）',
    dept_name           VARCHAR(64)     NOT NULL COMMENT '部门名称（如 设计部/生产部/质量部）',
    task_content        VARCHAR(200)    NOT NULL COMMENT '工作事项描述',
    task_status         VARCHAR(16)     NOT NULL DEFAULT 'todo' COMMENT '进度状态：todo=待开始，doing=进行中，done=已完成',
    sort_order          INT             NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    status              TINYINT         NOT NULL DEFAULT 1 COMMENT '大屏显示状态（0=隐藏，1=显示）',
    create_time         DATETIME        DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time         DATETIME        DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    create_by           BIGINT          DEFAULT NULL COMMENT '创建人ID',
    update_by           BIGINT          DEFAULT NULL COMMENT '更新人ID',
    is_deleted          TINYINT         NOT NULL DEFAULT 0 COMMENT '是否删除（0=否，1=是）',
    PRIMARY KEY (id),
    KEY idx_dss_date_status (schedule_date, status, is_deleted),
    KEY idx_dss_sort (sort_order ASC, schedule_time ASC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='设计大屏-部门工作安排表';

CREATE TABLE IF NOT EXISTS design_screen_notice (
    id                  BIGINT          NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    category            VARCHAR(32)     NOT NULL COMMENT '信息分类：NOTICE/TRAINING/REGULATION/KNOWLEDGE/OTHER',
    title               VARCHAR(200)    NOT NULL COMMENT '标题',
    content             VARCHAR(1000)   NOT NULL COMMENT '轮播展示内容',
    is_top              TINYINT         NOT NULL DEFAULT 0 COMMENT '是否置顶（0=否，1=是）',
    sort_order          INT             NOT NULL DEFAULT 0 COMMENT '排序号（升序）',
    start_time          DATETIME        DEFAULT NULL COMMENT '生效开始时间（为空表示立即生效）',
    end_time            DATETIME        DEFAULT NULL COMMENT '生效结束时间（为空表示长期有效）',
    status              TINYINT         NOT NULL DEFAULT 1 COMMENT '状态（0=停用/下架，1=启用/上架）',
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

CREATE TABLE IF NOT EXISTS design_screen_video (
    id                  BIGINT          NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    title               VARCHAR(200)    NOT NULL COMMENT '视频标题',
    description         VARCHAR(500)    DEFAULT NULL COMMENT '视频简介',
    source_type         TINYINT         NOT NULL DEFAULT 1 COMMENT '视频来源：1-平台上传文件，2-外部视频URL',
    file_id             VARCHAR(64)     DEFAULT NULL COMMENT '关联文件ID（file_detail.id）',
    video_url           VARCHAR(1000)   NOT NULL COMMENT '视频永久播放地址',
    cover_url           VARCHAR(1000)   DEFAULT NULL COMMENT '封面图地址（可选）',
    duration_seconds    INT             DEFAULT NULL COMMENT '视频时长（秒，可选）',
    sort_order          INT             NOT NULL DEFAULT 0 COMMENT '播放顺序（升序）',
    status              TINYINT         NOT NULL DEFAULT 1 COMMENT '状态（0=停用，1=启用投放）',
    create_time         DATETIME        DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time         DATETIME        DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    create_by           BIGINT          DEFAULT NULL COMMENT '创建人ID',
    update_by           BIGINT          DEFAULT NULL COMMENT '更新人ID',
    is_deleted          TINYINT         NOT NULL DEFAULT 0 COMMENT '是否删除（0=否，1=是）',
    PRIMARY KEY (id),
    KEY idx_dsv_status_sort (status, is_deleted, sort_order ASC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='设计大屏-教学视频投放表';

-- ============================================================
-- 二、字典、系统参数与菜单权限（事务内幂等写入）
-- ============================================================

START TRANSACTION;

-- 1. 文件业务类型字典（动态定位父字典 dict_code = '10'）
INSERT INTO sys_dict (parent_id, dict_code, dict_name, dict_value, level, sort, status)
SELECT p.id, '10.23', '大屏教学视频', 'design.screen.video', 2, 23, 1
FROM sys_dict p
WHERE p.dict_code = '10' AND p.is_deleted = 0
  AND NOT EXISTS (
      SELECT 1 FROM sys_dict d WHERE d.dict_code = '10.23' AND d.is_deleted = 0
  )
LIMIT 1;

-- 2. 大屏运行参数与教学视频上传限制（sys_config）
INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.overdue_warn_ratio', '设计大屏延期预警耗时比例', '0.8', 'number', 'design_screen', '0.8=达到80%预计设计耗时即预警，1.0=超过100%预警', 1, 1, 1, 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'design.screen.overdue_warn_ratio' AND is_deleted = 0);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.default_estimated_hours', '项目未配耗时时的默认兜底小时', '24', 'number', 'design_screen', '订单明细未配置预计耗时时的默认阈值（小时），0表示不预警', 1, 1, 2, 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'design.screen.default_estimated_hours' AND is_deleted = 0);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.online_ttl_seconds', '设计师在线状态判定时长(秒)', '600', 'number', 'design_screen', 'Redis活跃心跳TTL，默认10分钟内有操作或心跳视为在线', 1, 1, 3, 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'design.screen.online_ttl_seconds' AND is_deleted = 0);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.refresh_interval_seconds', '大屏实时数据刷新间隔(秒)', '30', 'number', 'design_screen', '前端大屏轮询实时数据接口的默认间隔', 1, 1, 4, 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'design.screen.refresh_interval_seconds' AND is_deleted = 0);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.video.allowed_extensions', '大屏教学视频允许格式', '.mp4,.webm', 'string', 'file', '大屏教学视频上传允许的文件扩展名（逗号分隔，需带前导点）', 1, 1, 5, 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'design.screen.video.allowed_extensions' AND is_deleted = 0);

UPDATE sys_config
SET config_value = '.mp4,.webm'
WHERE config_key = 'design.screen.video.allowed_extensions'
  AND config_value = 'mp4,webm'
  AND is_deleted = 0;

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'design.screen.video.max_size_mb', '大屏教学视频单文件上限(MB)', '500', 'number', 'file', '大屏教学视频单文件最大上传大小（MB）', 1, 1, 6, 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'design.screen.video.max_size_mb' AND is_deleted = 0);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'production.screen.default_time_range', '生产大屏默认统计维度', 'today', 'string', 'design_screen', '生产大屏默认查询维度：today=今日，week=本周，month=本月，year=本年', 1, 1, 7, 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'production.screen.default_time_range' AND is_deleted = 0);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'production.screen.auto_switch_enabled', '生产大屏自动切换维度开关', '0', 'string', 'design_screen', '是否开启生产大屏自动轮播切换今日/本周/本月/本年：0=关闭，1=开启', 1, 1, 8, 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'production.screen.auto_switch_enabled' AND is_deleted = 0);

INSERT INTO sys_config (config_key, config_name, config_value, config_type, config_group, config_desc, is_system, is_public, sort, status)
SELECT 'production.screen.auto_switch_interval_seconds', '生产大屏自动切换间隔(秒)', '30', 'number', 'design_screen', '开启自动切换后每隔多少秒切换到下一个统计维度', 1, 1, 9, 1
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key = 'production.screen.auto_switch_interval_seconds' AND is_deleted = 0);

-- 3. 菜单资源：模块管理（resource_code = 'Module'）-> 设计大屏管理
INSERT INTO sys_resource (parent_id, resource_name, resource_code, resource_type, icon, path, component, sort, visible, status)
SELECT m.id, '设计大屏管理', 'DesignScreenManage', 2, '&#xe62e;', '/designScreenManage', 'business/designScreenManage.vue', 10, 1, 1
FROM sys_resource m
WHERE m.resource_code = 'Module' AND m.is_deleted = 0
  AND NOT EXISTS (
      SELECT 1 FROM sys_resource r WHERE r.resource_code = 'DesignScreenManage' AND r.is_deleted = 0
  )
LIMIT 1;

-- 若目标库此前已建过该菜单，幂等确保归属模块管理且图标正确
UPDATE sys_resource target
JOIN sys_resource m ON m.resource_code = 'Module' AND m.is_deleted = 0
SET target.parent_id = m.id,
    target.sort = 10,
    target.icon = '&#xe62e;',
    target.path = '/designScreenManage',
    target.component = 'business/designScreenManage.vue'
WHERE target.resource_code = 'DesignScreenManage'
  AND target.is_deleted = 0;

-- 4. 角色授权：授予 超级管理员(admin)、设计管理员(designer-manager)、公司管理员(company-admin)
INSERT INTO sys_role_resource (role_id, resource_id)
SELECT r.id, res.id
FROM sys_role r
JOIN sys_resource res ON res.resource_code = 'DesignScreenManage' AND res.is_deleted = 0
WHERE r.role_code IN ('admin', 'designer-manager', 'company-admin')
  AND r.is_deleted = 0
  AND NOT EXISTS (
      SELECT 1 FROM sys_role_resource rr
      WHERE rr.role_id = r.id AND rr.resource_id = res.id
  );

COMMIT;
