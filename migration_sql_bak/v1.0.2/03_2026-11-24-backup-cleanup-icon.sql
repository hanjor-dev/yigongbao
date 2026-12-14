-- PC 侧栏使用 iconfont，替换旧菜单中写入的组件名称。
UPDATE sys_resource
SET icon = '&#xe612;'
WHERE resource_code = 'BackupCleanup' AND is_deleted = 0 AND icon = 'Delete';
