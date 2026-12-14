-- 更新旧版初始化脚本的阅片器默认值；保留自定义地址、禁用及已删除的记录。
UPDATE sys_config
SET config_value = 'http://view.yigongbao.com.cn:8080/#/aiView'
WHERE config_key = 'imaging.viewer.base_url'
  AND BINARY config_value = 'http://81.70.104.108:8082/#/aiView'
  AND status = 1 AND is_deleted = 0;
