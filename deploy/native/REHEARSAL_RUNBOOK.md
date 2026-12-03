# 医工宝原生发布与运行手册 · prod 演练

适用于空白 Ubuntu 24.04 或 OpenCloudOS 9.6 演练机。先完成 [基础环境准备](README.md#从零搭建隔离演练机)。正式生产使用 [生产发布手册](RELEASE_RUNBOOK.md)。当前仓库的独立配置模板是旧版留档，演练以本手册配置为准。

演练激活 Spring Boot 的 `prod` Profile，以 `native-rehearsal` 覆盖主机路径和外部集成。Java 监听 `127.0.0.1:8082`。MySQL、Redis 和 Nginx 使用系统服务。以下服务器命令用有 sudo 权限的部署用户执行，在每个本地 PowerShell 会话中设置 `$target = Read-Host "新测试机 SSH 目标（用户@主机）"`，核对目标后再上传。

## 1. 打包后端 JAR

在 Windows 构建机的后端仓库根目录执行：

```powershell
mvn -f yigongbao-parent/pom.xml -pl yigongbao-boot -am clean package -DskipTests
if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
$jar = 'yigongbao-parent/yigongbao-boot/target/yigongbao-boot-1.0.0.jar'
Get-FileHash $jar -Algorithm SHA256
scp $jar "${target}:~/yigongbao-release.jar"
if ($LASTEXITCODE) { throw "JAR upload failed" }
```

文件名随版本变化，以实际生成的 Spring Boot 可执行 JAR 为准。记录源码版本和 SHA256。Docker 和原生部署共用这份产物，Profile 由启动时选择。构建命令跳过测试，正式发布须按项目流程执行测试。

## 2. 恢复 MySQL 并生成运行变量（空白演练机）

空白演练库使用当前版本的 [建表脚本](../../sql/ddl.sql) 和 [初始化数据](../../sql/init.sql)。上传工具分别命名为 `00_schema.sql`、`01_seed.sql`，生成内容校验清单。新库从当前结构和种子启动，订单业务数据由本次演练单独创建。已有生产或演练实例的增量见[发布 SQL 清单](../../update_deploy_sql/README.md)。

在本地后端仓库根目录运行，记录输出的顺序、SHA256 和服务器暂存目录：

```powershell
./deploy/native/upload-release-sql.ps1 -Target $target -Mode init
```

在测试机 SSH Bash 执行。填入本次上传输出的目录名。先核对计划与本机记录一致，再继续下一块。

```bash
read -r -p '本次上传目录名（仅 yigongbao-sql- 开头的最后一段）: ' batch
STAGE="$HOME/$batch"
DB=yigongbao_rehearsal
[[ "$batch" =~ ^yigongbao-sql-[0-9a-f]{32}$ ]] &&
bash "$STAGE/run-release-sql.sh" init plan "$DB"
```

确认是新测试机且 `sudo mysql` 可通过本地 socket 管理实例。以下创建全新库；同名库已存在会报错并停止。执行器逐个用 MySQL 客户端读取完整文件（支持 DELIMITER），首次失败即停。日志位于本次批次的 `migration-run/`，DDL 可能已部分提交，应保留日志、核查原因，重新初始化须使用新的空库及批次。

```bash
sudo mysql -e "CREATE DATABASE \`$DB\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;" &&
sudo bash "$STAGE/run-release-sql.sh" init apply "$DB" &&
sudo cat "$STAGE/migration-run/status.tsv"
```

**测试机 `150.158.82.46` 后续每次发布都必须沿用本次发布已确认的 `APP_SIGN_SECRET` 原值。** 权威来源为该机 `/home/app/yigongbao-native/yigongbao-native-java-8082/runtime.env`。停服前确认该项与当前 Java 进程一致，并保留仅 root 可读的配置备份。已有实例重发时跳过本节的建库、建用户和生成运行配置步骤。重装同一环境时从受限备份恢复该值；缺失或无法确认时暂停发布，禁止临时生成。

重新构建 PC 或 H5 时按[前端签名核对步骤](FRONTEND_REHEARSAL.md)使用该原值。后端继续由 systemd 在启动时读取原有 `runtime.env`。启动后核对 Java 进程中的该项与发布前备份逐字节一致，只记录核对结果。下方命令仅用于首次初始化空白环境，提示输入时使用目标环境已确认的原值。

核对 `migration-run/status.tsv` 中 schema 和 seed 均为 OK。执行下方查询核对订单表初始为零行、工作时段字典、模型备注、文书确认时间和 UDI 字段，然后使用合成订单演练。若需要演练真实恢复，请在获准环境按[生产切换手册](PRODUCTION_CUTOVER.md)单独校验受限备份。

```bash
sudo mysql "$DB" -e "SELECT COUNT(*) AS tables_in_db FROM information_schema.tables WHERE table_schema=DATABASE(); SELECT COUNT(*) AS orders FROM order_main; SHOW COLUMNS FROM order_main LIKE 'visual_model_remark'; SHOW COLUMNS FROM design_processing_application_document LIKE 'confirmed_at'; SELECT TABLE_NAME,COLUMN_TYPE,COLUMN_DEFAULT FROM information_schema.columns WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('order_main','order_draft') AND COLUMN_NAME='provide_udi';"
```

```bash
(
set -euo pipefail
umask 077
BACKEND=/home/app/yigongbao-native/yigongbao-native-java-8082
sudo test ! -e "$BACKEND/runtime.env"
db_pass=$(openssl rand -hex 32)
IFS= read -r -s -p '输入当前 PC、H5 与后端共用的 APP_SIGN_SECRET 原值: ' sign_secret
printf '\n'
[[ -n "$sign_secret" ]]
default_pass=$(openssl rand -hex 16)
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

演练账号仅对目标库有业务读写权限。若验收备份子系统机器接口，使用 `sudoedit /home/app/yigongbao-native/yigongbao-native-java-8082/runtime.env` 写入 `BACKUP_SHARED_HMAC_SECRET`，逐字复制本地备份子系统当前生效值，重启 Java 后验签。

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
if [[ -f /etc/opencloudos-release ]]; then
  MYSQL_UNIT=mysqld.service
  REDIS_UNIT=redis.service
else
  MYSQL_UNIT=mysql.service
  REDIS_UNIT=redis-server.service
fi
sudo tee /etc/systemd/system/yigongbao-native.service >/dev/null <<UNIT
[Unit]
Description=Yigongbao native prod rehearsal
After=network.target $MYSQL_UNIT $REDIS_UNIT
Requires=$MYSQL_UNIT $REDIS_UNIT

[Service]
Type=simple
User=yigongbao-native
Group=yigongbao-native
WorkingDirectory=/home/app/yigongbao-native/yigongbao-native-java-8082
Environment=SPRING_PROFILES_ACTIVE=prod,native-rehearsal
Environment=SPRING_CONFIG_ADDITIONAL_LOCATION=file:/home/app/yigongbao-native/yigongbao-native-java-8082/config/
EnvironmentFile=/home/app/yigongbao-native/yigongbao-native-java-8082/runtime.env
ExecStart=/usr/bin/java -Djava.awt.headless=true -Xms2g -Xmx4g -XX:MaxDirectMemorySize=512m -jar /home/app/yigongbao-native/yigongbao-native-java-8082/app.jar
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
sudo systemctl start "$MYSQL_UNIT" "$REDIS_UNIT"
redis-cli ping
sudo systemctl start yigongbao-native
sudo journalctl -u yigongbao-native -n 80 --no-pager
```

等待日志显示 `Started YigongbaoApplication`，核对激活的 Profile 为 `prod,native-rehearsal`。Java 就绪后先直连后端检查：

```bash
curl -fsS "http://127.0.0.1:8082/api/system/config/key?key=captcha.cooldown.seconds"
```

完整系统演练必须先执行 [PC、H5 和 Nginx 部署](FRONTEND_REHEARSAL.md)，再运行下方 Nginx 检查。
```bash
sudo nginx -t && sudo systemctl start nginx
systemctl is-active "$MYSQL_UNIT" "$REDIS_UNIT" yigongbao-native nginx
sudo ss -lnt
for port in 8080 8083; do
  curl -fsS -o /dev/null "http://127.0.0.1:$port/"
  curl -fsS "http://127.0.0.1:$port/yi/system/config/key?key=captcha.cooldown.seconds"
  echo
done
```

确认 Java、Nginx、MySQL 和 Redis 均只监听预期地址，接口响应除了 HTTP 成功还应返回业务成功和预期配置值。当前 JAR 未引入 Actuator，采用实际 API 探测。若 Nginx 已运行，配置更新后用 `sudo nginx -t && sudo systemctl reload nginx`。

```powershell
ssh -N -o ExitOnForwardFailure=yes -L 8080:127.0.0.1:8080 -L 8083:127.0.0.1:8083 $target
```

在本机验证 PC `http://localhost:8080/` 和 H5 `http://localhost:8083/`。检查首页、路由刷新、静态资源、未登录拦截。用授权演练账号验证订单列表及详情、测试文件上传下载和通知 WebSocket。邮件、设备连接和历史云文件需接入相应演练资源后单独验收。登录 PC 打开订单统计页，确认 `/yi/order/statistics/overview` 返回业务成功，并按该次请求的 traceId 核对 Java 验签日志。完成后查看 Java WARN/ERROR、journal 和 Nginx 日志，再决定是否启用 `sudo systemctl enable yigongbao-native nginx`。

演练结束用 `sudo systemctl stop yigongbao-native` 关闭后端。仅当 Nginx 专用于这次演练时才一并停止。如更换版本，先备份 JAR、前端产物、配置和数据库，发布前端时先写完新版目录再切换。回退时切回旧后端；只有随版本更新过前端时才恢复旧前端。有不兼容迁移时回到匹配的数据库与文件版本后再启动。

早期快照和迁移流程曾于 2026-11-19 在重装后的 OpenCloudOS 9.6 演练机验证。系统服务与 Nginx 配置路径差异见 [OpenCloudOS 演练差异](README.md#opencloudos-96-演练差异)。本次不涉及真实生产 COS、旧数据源、邮件或设备 WebSocket 的联调。



