-- 统计报表 → 订单分析。沿用已有父菜单的角色授权。
START TRANSACTION;

SET @statistics_parent_id := (
    SELECT id FROM sys_resource WHERE resource_code = 'Statistical' AND is_deleted = 0
);

INSERT INTO sys_resource (parent_id, resource_name, resource_code, resource_type, path, component, sort, visible, status, is_deleted)
SELECT @statistics_parent_id, '订单分析', 'OrderStatistics', 2, '/statistical/index', 'statistical/index.vue', 1, 1, 1, 0
WHERE @statistics_parent_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM sys_resource WHERE resource_code = 'OrderStatistics' AND is_deleted = 0);

INSERT INTO sys_role_resource (role_id, resource_id)
SELECT parent_grant.role_id, child.id
FROM sys_role_resource parent_grant
JOIN sys_resource child ON child.parent_id = parent_grant.resource_id
    AND child.resource_code = 'OrderStatistics' AND child.is_deleted = 0
WHERE parent_grant.resource_id = @statistics_parent_id
  AND NOT EXISTS (
      SELECT 1 FROM sys_role_resource assigned WHERE assigned.role_id = parent_grant.role_id AND assigned.resource_id = child.id
  );

COMMIT;
