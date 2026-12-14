-- 上线前执行。旧版可能已建表但只按项目回填；新版按迁移记录判断是否需要补齐。
CREATE TABLE IF NOT EXISTS rebuild_body_part_category (
    body_part_id   BIGINT      NOT NULL COMMENT '重建部位ID',
    category_code  VARCHAR(20) NOT NULL COMMENT '项目分类字典编码（字典组13）',
    PRIMARY KEY (body_part_id, category_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='部位允许的重建项目分类';

CREATE TABLE IF NOT EXISTS data_migration_history (
    migration_key VARCHAR(100) NOT NULL PRIMARY KEY,
    applied_at    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='已完成的一次性数据迁移';

-- 记录与回填一并提交，失败可重试。唯一键确保同时执行时只有一个事务负责初始化。
START TRANSACTION;
INSERT IGNORE INTO data_migration_history (migration_key) VALUES ('017_rebuild_body_part_all_categories');
SET @initialize_part_categories = ROW_COUNT();

INSERT INTO rebuild_body_part_category (body_part_id, category_code)
SELECT part.id AS body_part_id, category.dict_code AS category_code
FROM rebuild_body_part part
CROSS JOIN sys_dict category
JOIN sys_dict category_group ON category_group.id = category.parent_id
LEFT JOIN rebuild_body_part_category existing
    ON existing.body_part_id = part.id AND existing.category_code = category.dict_code
WHERE @initialize_part_categories = 1 AND existing.body_part_id IS NULL
  AND part.is_deleted = 0
  AND category_group.dict_code = '13' AND category_group.parent_id = 0
  AND category_group.status = 1 AND category_group.is_deleted = 0
  AND category.status = 1 AND category.is_deleted = 0 AND TRIM(category.dict_name) <> '';
COMMIT;
