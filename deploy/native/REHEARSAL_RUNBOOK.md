# 医工宝原生发布与运行手册 · prod 演练

适用于空白 Ubuntu 24.04 或 OpenCloudOS 9.6 演练机。先完成 [基础环境准备](README.md#从零搭建隔离演练机)。正式生产使用 [生产发布手册](RELEASE_RUNBOOK.md)。当前仓库的独立配置模板是旧版留档，演练以本手册配置为准。

演练激活 Spring Boot 的 `prod` Profile，以 `native-rehearsal` 覆盖主机路径和外部集成。Java 监听 `127.0.0.1:8082`。MySQL、Redis 和 Nginx 使用系统服务。以下服务器命令用有 sudo 权限的部署用户执行，SCP 示例中的主机为 `ubuntu@150.158.82.46`。

## 1. 打包后端 JAR

在 Windows 构建机的后端仓库根目录执行：

```powershell
mvn -f yigongbao-parent/pom.xml -pl yigongbao-boot -am clean package -DskipTests
if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
$jar = 'yigongbao-parent/yigongbao-boot/target/yigongbao-boot-1.0.0.jar'
Get-FileHash $jar -Algorithm SHA256
scp $jar ubuntu@150.158.82.46:~/yigongbao-release.jar
```

文件名随版本变化，以实际生成的 Spring Boot 可执行 JAR 为准。记录源码版本和 SHA256。Docker 和原生部署共用这份产物，Profile 由启动时选择。构建命令跳过测试，正式发布须按项目流程执行测试。

## 2. 恢复 MySQL 并生成运行变量（空白演练机）

正式生产请转到 [生产发布手册](RELEASE_RUNBOOK.md)。本手册的备份只用于隔离演练。
使用线上备份 `backup-20261116.sql`，旧 `ddl.sql` 和 `init.sql` 不参与恢复。上传前检查 SQL 中是否包含固定的库名、跨库语句、`USE`、`DEFINER` 或全局操作。该快照此前以独立库恢复过，基线为 69 张表、3,435 条主订单。备份包含线上数据，仅用于授权的隔离演练。

先在服务器建立暂存目录，然后从构建机上传：

```bash
install -d -m 0700 "$HOME/yigongbao-restore"
```

```powershell
Push-Location 'E:/06_AppDatas/XTerminal_Download/81.70.104.108/202611161409'
try {
    scp ./backup-20261116.sql ubuntu@150.158.82.46:~/yigongbao-restore/
    if ($LASTEXITCODE -ne 0) { throw 'Backup upload failed' }
} finally {
    Pop-Location
}
```

在服务器执行以下一次性 Bash 命令。目标库和账号应尚不存在。失败后检查已创建的库和账号，再决定清理或另建目标库；不要直接在部分导入的库上重跑。

```bash
(
set -euo pipefail
umask 077
BACKEND=/home/app/yigongbao-native/yigongbao-native-java-8082
DUMP="$HOME/yigongbao-restore/backup-20261116.sql"
DB=yigongbao_restore_20261116
test -s "$DUMP"
sudo test ! -e "$BACKEND/runtime.env"

import_pass=$(openssl rand -hex 32)
db_pass=$(openssl rand -hex 32)
sign_secret=$(openssl rand -hex 32)
default_pass=$(openssl rand -hex 16)

sudo mysql -e "CREATE DATABASE $DB CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
sudo mysql <<SQL
CREATE USER 'yigongbao_restore_tmp'@'localhost' IDENTIFIED BY '$import_pass';
GRANT ALL PRIVILEGES ON $DB.* TO 'yigongbao_restore_tmp'@'localhost';
SQL
cleanup_import_user() {
  sudo mysql -e "DROP USER IF EXISTS 'yigongbao_restore_tmp'@'localhost';"
}
trap cleanup_import_user EXIT
MYSQL_PWD="$import_pass" mysql --binary-mode --default-character-set=utf8mb4 \
  -u yigongbao_restore_tmp "$DB" < "$DUMP"
sudo mysql -Nse "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DB' AND table_type='BASE TABLE'; SELECT COUNT(*) FROM $DB.order_main;"
cleanup_import_user
trap - EXIT

sudo mysql <<SQL
CREATE USER 'yigongbao_native'@'127.0.0.1' IDENTIFIED BY '$db_pass';
GRANT SELECT, INSERT, UPDATE, DELETE ON $DB.* TO 'yigongbao_native'@'127.0.0.1';
SQL
sudo install -o root -g root -m 0600 /dev/null "$BACKEND/runtime.env"
sudo tee "$BACKEND/runtime.env" >/dev/null <<ENV
DB_HOST=127.0.0.1
DB_PORT=3306
DB_NAME=$DB
DB_USERNAME=yigongbao_native
DB_PASSWORD=$db_pass
REDIS_HOST=127.0.0.1
REDIS_PORT=6379
REDIS_PASSWORD=
APP_SIGN_SECRET=$sign_secret
DEFAULT_PASSWORD=$default_pass
MAIL_HOST=127.0.0.1
MAIL_PORT=2525
MAIL_USERNAME=rehearsal
MAIL_PASSWORD=
SMS_MOCK_REDIRECT_EMAIL=
NATIVE_FILE_BASE_URL=http://localhost:8080/api/files/public/
ENV

MYSQL_PWD="$db_pass" mysql --protocol=TCP -h 127.0.0.1 -u yigongbao_native \
  -Nse 'SELECT COUNT(*) FROM order_main;' "$DB"
)
```

核查输出后清理服务器上的暂存 SQL，例如 `unlink "$HOME/yigongbao-restore/backup-20261116.sql"`。数据库用户仅对目标库有应用读写权限，DDL 和迁移由管理员执行。MySQL 的 3306/33060 只绑定回环地址，未配置直接远程连接。偶尔运维可用 SSH 后执行 `sudo mysql`。一次性恢复使用以上命令即可；频繁执行时，再将独立空库检查、恢复、校验和清理封装成脚本。

### 导入快照后执行两份迁移

本次初始化按以下顺序完成。69 张表和 3,435 条主订单是**快照刚导入时**的核验基线。

1. 导入 `backup-20261116.sql` 到 `yigongbao_restore_20261116`。
2. 执行 [备份模块一体化迁移](../../yigongbao-parent/sql/migration/2026-10-27-backup-production-migration.sql)，创建备份与恢复相关结构，并执行历史数据回填和权限配置。该文件已合并相关子脚本，不再逐个执行这些子脚本。
3. 执行 [设计模型备注迁移](../../yigongbao-parent/sql/migration/migration-20261117-add-design-model-remark.sql)，为 `order_main` 加上 `visual_model_remark`。

先从后端仓库根目录上传两份迁移：

```powershell
scp yigongbao-parent/sql/migration/2026-10-27-backup-production-migration.sql yigongbao-parent/sql/migration/migration-20261117-add-design-model-remark.sql ubuntu@150.158.82.46:~/yigongbao-restore/
```

```bash
(
set -euo pipefail
DB=yigongbao_restore_20261116
STAGE="$HOME/yigongbao-restore"
sudo mysql --default-character-set=utf8mb4 "$DB" \
  < "$STAGE/2026-10-27-backup-production-migration.sql"

# 备份脚本成功后继续。备注列已存在时，先核对定义，避免重复 ADD COLUMN。
column_count=$(sudo mysql -Nse "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='$DB' AND table_name='order_main' AND column_name='visual_model_remark';")
if [ "$column_count" = 0 ]; then
  sudo mysql --default-character-set=utf8mb4 "$DB" \
    < "$STAGE/migration-20261117-add-design-model-remark.sql"
fi

sudo mysql "$DB" -e "SHOW COLUMNS FROM order_backup_receipt WHERE Field = 'backup_completeness'; SHOW COLUMNS FROM order_restore_session WHERE Field = 'manifest_schema_version'; SHOW COLUMNS FROM order_main WHERE Field = 'visual_model_remark';"
)
```

两份迁移都对恢复库执行，应用保持停止。检查备份脚本各阶段输出，并确认末尾三项查询均返回字段，备注字段类型为 `varchar(500)`。备份脚本要求 `Backup` 父资源处于启用状态，且 `admin`、`company-admin` 角色各有一条启用且未删除的记录。MySQL DDL 会隐式提交，迁移报错时可能已经写入部分变更，应先检查失败位置和当前库状态，再决定恢复快照或修复后续步骤。校验通过后再继续发布。

备份回填的结构迁移成功并不代表 COS 对象引用已可用于清理。2026-11-19 演练中，该快照回填的 58,660 条 COS 引用缺少可识别 Bucket，水位状态为 `NEEDS_REVIEW`。可继续做隔离的核心应用验收；正式开启 COS 清理或删除前，必须核对这些对象引用所属的实际 Bucket 并重新验收。不要用默认 Bucket 批量替换未经核实的引用。

## 3. 安装后端、设置 prod 配置及 systemd

在服务器执行，先比较传输前后的 SHA256：

```bash
BACKEND=/home/app/yigongbao-native/yigongbao-native-java-8082
sha256sum "$HOME/yigongbao-release.jar"
sudo install -o root -g root -m 0644 "$HOME/yigongbao-release.jar" "$BACKEND/app.jar"
```

JAR 中的 `application.yml` 默认激活 `dev`，并可选加载类路径的 `application-backup.yml` 和工作目录下的 `.env`（Java properties 格式）。本次由 systemd 显式指定 `prod,native-rehearsal`，读取 JAR 内 `application-prod.yml`，再加载服务器外部 `config/application-native-rehearsal.yml`。`runtime.env` 则由 systemd 作为环境变量注入，提供 YAML 中的占位符。无需修改源码内的 YAML 或 Docker Compose，也无需在工作目录再放一个 `.env`。

创建覆盖文件。保留 prod 的应用逻辑和 `/api` 上下文，仅将数据库连接、外部存储等切到演练配置：

```bash
BACKEND=/home/app/yigongbao-native/yigongbao-native-java-8082
sudo tee "$BACKEND/config/application-native-rehearsal.yml" >/dev/null <<'YAML'
server:
  address: 127.0.0.1
  port: 8082

spring:
  datasource:
    url: jdbc:mysql://${DB_HOST}:${DB_PORT}/${DB_NAME}?characterEncoding=UTF-8&connectionCollation=utf8mb4_unicode_ci&serverTimezone=Asia/Shanghai&sslMode=DISABLED&allowPublicKeyRetrieval=true

dromara:
  x-file-storage:
    default-platform: local-plus-1
    tencent-cos:
      - platform: tencent-cos-1
        enable-storage: false
    aliyun-oss:
      - platform: aliyun-oss-1
        enable-storage: false
    local-plus:
      - platform: local-plus-1
        enable-storage: true
        enable-access: true
        domain: "${NATIVE_FILE_BASE_URL}"
        path-patterns: /files/public/**
        storage-path: /home/app/yigongbao-native/yigongbao-native-java-8082/files/

yigongbao:
  legacy-datasource:
    enabled: false
  backup:
    cos-deletion-enabled: false

springdoc:
  api-docs:
    enabled: false
  swagger-ui:
    enabled: false
YAML
sudo chmod 0644 "$BACKEND/config/application-native-rehearsal.yml"
```

上面的 JDBC 参数仅用于本机回环演练。远程正式数据库应使用经验证的 TLS 配置。当前不接真实邮件、短信或云存储。需要验收验证码时，应先接入隔离的邮件捕获服务及演练收件地址。现有 prod 短信实现是 Mock，并依赖配置转发邮箱。线上历史文件也不会因导入 SQL 自动复制到本地文件目录。正式开放前应另行配置 TLS、文件存储及所需外部服务。

用 `sudoedit "$BACKEND/runtime.env"` 改主机、端口、库名和密钥，用 `sudoedit "$BACKEND/config/application-native-rehearsal.yml"` 改应用绑定及文件路径。保留运行变量文件的 root 所有权和 0600 权限。修改后重启 Java。替换 unit 或修改 drop-in 时要先 `sudo systemctl daemon-reload`。

```bash
sudo tee /etc/systemd/system/yigongbao-native.service >/dev/null <<'UNIT'
[Unit]
Description=Yigongbao native prod rehearsal
After=network.target mysql.service redis-server.service
Requires=mysql.service redis-server.service

[Service]
Type=simple
User=yigongbao-native
Group=yigongbao-native
WorkingDirectory=/home/app/yigongbao-native/yigongbao-native-java-8082
Environment=SPRING_PROFILES_ACTIVE=prod,native-rehearsal
Environment=SPRING_CONFIG_ADDITIONAL_LOCATION=file:/home/app/yigongbao-native/yigongbao-native-java-8082/config/
EnvironmentFile=/home/app/yigongbao-native/yigongbao-native-java-8082/runtime.env
ExecStart=/usr/bin/java -Djava.awt.headless=true -Xms256m -Xmx1024m -jar /home/app/yigongbao-native/yigongbao-native-java-8082/app.jar
Restart=on-failure
RestartSec=5
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=read-only
ReadWritePaths=/home/app/yigongbao-native/yigongbao-native-java-8082/logs /home/app/yigongbao-native/yigongbao-native-java-8082/files
UMask=0027

[Install]
WantedBy=multi-user.target
UNIT
sudo systemd-analyze verify /etc/systemd/system/yigongbao-native.service
sudo systemctl daemon-reload
```

无需编写启停脚本。`sudo systemctl start|stop|restart yigongbao-native` 中选择对应动作即可。控制台日志用 `sudo journalctl -u yigongbao-native -n 100 --no-pager`，实时跟踪用 `-f`。Logback 在后端 `logs/` 下按 INFO/WARN/ERROR 写文件，按日期和 10 MB 阈值分片，保留 7 个日期周期，启动时清理过期归档，未设置归档总容量或压缩。Nginx 日志在 `/var/log/nginx/`，新主机的轮换策略以 `/etc/logrotate.d/nginx` 为准。

## 4. 启动、验收与回退

空白演练机确认库结构与 JAR 对应后执行：

```bash
sudo systemctl start mysql redis-server
redis-cli ping
sudo systemctl start yigongbao-native
sudo journalctl -u yigongbao-native -n 80 --no-pager
```

等待日志显示 `Started YigongbaoApplication`，核对激活的 Profile 为 `prod,native-rehearsal`。Java 就绪后先直连后端检查：

```bash
curl -fsS "http://127.0.0.1:8082/api/system/config/key?key=captcha.cooldown.seconds"
```

如需要浏览器验收，先执行 [可选前端部署](FRONTEND_REHEARSAL.md)，再运行下方 Nginx 检查。
```bash
sudo nginx -t && sudo systemctl start nginx
systemctl is-active mysql redis-server yigongbao-native nginx
sudo ss -lnt
for port in 8080 8083; do
  curl -fsS -o /dev/null "http://127.0.0.1:$port/"
  curl -fsS "http://127.0.0.1:$port/yi/system/config/key?key=captcha.cooldown.seconds"
  echo
done
```

确认 Java、Nginx、MySQL 和 Redis 均只监听预期地址，接口响应除了 HTTP 成功还应返回业务成功和预期配置值。当前 JAR 未引入 Actuator，采用实际 API 探测。若 Nginx 已运行，配置更新后用 `sudo nginx -t && sudo systemctl reload nginx`。

```sh
ssh -N -o ExitOnForwardFailure=yes -L 8080:127.0.0.1:8080 -L 8083:127.0.0.1:8083 ubuntu@150.158.82.46
```

在本机验证 PC `http://localhost:8080/` 和 H5 `http://localhost:8083/`。检查首页、路由刷新、静态资源、未登录拦截。用授权演练账号验证订单列表及详情、测试文件上传下载和通知 WebSocket。邮件、设备连接和历史云文件需接入相应演练资源后单独验收。完成后查看 Java WARN/ERROR、journal 和 Nginx 日志，再决定是否启用 `sudo systemctl enable yigongbao-native nginx`。

演练结束用 `sudo systemctl stop yigongbao-native` 关闭后端。仅当 Nginx 专用于这次演练时才一并停止。如更换版本，先备份 JAR、前端产物、配置和数据库，发布前端时先写完新版目录再切换。回退时切回旧后端；只有随版本更新过前端时才恢复旧前端。有不兼容迁移时回到匹配的数据库与文件版本后再启动。

本手册的隔离流程已于 2026-11-19 在重装后的 OpenCloudOS 9.6 演练机验证。系统服务与 Nginx 配置路径差异见 [OpenCloudOS 演练差异](README.md#opencloudos-96-演练差异)。本次不涉及真实生产 COS、旧数据源、邮件或设备 WebSocket 的联调。



