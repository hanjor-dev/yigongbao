# 医工宝生产发布手册 · Java、MySQL、Redis 全部迁为原生服务

生产现状是 Java、MySQL、Redis 均在 Docker 中，Nginx 和 PC/H5 已原生部署。切换后 **Java、MySQL 和 Redis 全部由 systemd 管理，现有 Nginx、前端和 COS 沿用**。先读 [生产环境准备](README.md)。新装服务器的试跑走 [隔离演练手册](REHEARSAL_RUNBOOK.md)。生产绝不使用 11 月 16 日的演练快照覆盖当前业务库。

生产基线：OpenCloudOS 9.4，旧 Compose 位于 `/home/app/yigongbao-java-prod-8082`。新 JAR 使用 `prod,native-prod`，监听 `127.0.0.1:8082`；原生 MySQL 库名仍为 `yigongbao`，保留 `root` 用户名并轮换为新生成的强密码；Redis 固定为 `7.4.9`，继续使用原密码和 AOF。COS、`APP_SIGN_SECRET`、已启用的旧医工宝数据源及邮件配置保留。以线上只读盘点为基线，切换当天复核。

按步骤一次执行一个代码块。`powershell` 在本地构建机运行，`bash` 在生产 SSH 会话运行，`sql` 在连接到目标实例的 MySQL 会话运行。出现错误先停在当前步骤排查，不继续执行后续块。需要选择数据库拓扑或填写占位值时，以已核对的现网状态为准。

**仅获得生产连接或查看权限时，不执行本手册。** 先使用 [基础环境的只读核查](README.md#切换前只读核查) 收集现网信息。下面的上传、安装、备份和启停等操作均属于正式发布，需取得单独的生产变更授权。

## 1. 选定版本、构建、上传

构建机用 JDK 21 和 Maven。从已评审的发布版本构建，先核对工作区，避免混入未发布文件。构建要通过项目约定的测试；下面的打包命令假设测试已在 CI 或发布前完成。

```powershell
git status --short
git rev-parse HEAD
mvn -f yigongbao-parent/pom.xml -pl yigongbao-boot -am clean package -DskipTests
if ($LASTEXITCODE -ne 0) { throw 'Maven build failed' }
$jar = Get-ChildItem 'yigongbao-parent/yigongbao-boot/target/yigongbao-boot-*.jar'
if ($jar.Count -ne 1) { throw 'Confirm the release JAR before uploading' }
Get-FileHash $jar.FullName -Algorithm SHA256
$target = Read-Host '已核实的生产 SSH 目标，格式 用户@主机'
scp ("./yigongbao-parent/yigongbao-boot/target/" + $jar.Name) "${target}:~/yigongbao-release.jar"
if ($LASTEXITCODE -ne 0) { throw 'JAR upload failed' }
```

记录版本和哈希。上传的是可执行 JAR，不是 `.jar.original`。不需要重新打包或上传 PC/H5，不把密码放进 JAR。

## 2. 查清现场拓扑并记录回退点

在生产 SSH 会话运行以下检查。以下例子使用仓库的旧后端容器名，若现场不同，后续全部替换为核实的实际名称。

```bash
hostname -f
cat /etc/os-release
free -h
df -h /home/app
sudo ss -lntp
sudo docker ps --format 'table {{.Names}}\t{{.Ports}}\t{{.Status}}'
sudo docker port yigongbao-mysql 3306/tcp
sudo docker port yigongbao-redis 6379/tcp
sudo nginx -t
sudo nginx -T 2>&1 | grep -E 'server_name|listen |root |proxy_pass'
```

预期有三个旧容器。若实际名称、端口或数据卷不同，先核实再替换下文变量。记录并检查：

| 项目 | 现场取值方式 |
| --- | --- |
| 主库 MySQL | 实测旧容器 MySQL 8.0.46，映射 `3308 → 3306`。旧端口和旧密码仅用于源库。原生目标为 `127.0.0.1:3306`，用 `root` 和新强密码访问 `yigongbao` |
| Redis | 旧 Redis 7.4.9 占用宿主机 `6379`，停容器后由原生 Redis **7.4.9** 接管 `127.0.0.1:6379`，恢复 RDB v12，保留密码、DB 编号及 AOF |
| 生产前端 | 线上导出主域名 `view.yigongbao.com.cn`，按终端分流到 PC/H5。以现网配置为准，保留域名、TLS、现有静态文件、下载和两类 WebSocket 路由 |
| 8082 占用 | 旧容器对 IPv4、IPv6 均发布 8082，新 JAR 只绑定 IPv4 回环。生产 `localhost` 同时解析为 `::1` 和 `127.0.0.1`，按下方步骤明确上游地址 |
| 回退 | 记录三个旧容器的名称、镜像 ID、重启策略、Compose 文件和卷名。保留三个旧容器，不运行 `docker compose down`，不删除卷 |

以部署账号执行下列命令保存旧配置。Docker inspect 原件、旧 `.env` 和 Compose 文件只存 root 专用目录。旧目录和文件权限较宽，本次不递归修改旧部署目录。三个旧容器实测重启策略均为 `unless-stopped`，切换前再确认。

```bash
BACKUP=/root/yigongbao-cutover-$(date +%Y%m%d-%H%M%S)
sudo install -d -o root -g root -m 0700 "$BACKUP"
sudo bash -c 'umask 077; docker inspect "$1" "$2" "$3" > "$4/old-stack.inspect.json"; nginx -T > "$4/nginx.conf.export" 2> "$4/nginx-config-check.log"' \
  bash yigongbao-app yigongbao-mysql yigongbao-redis "$BACKUP"
sudo install -m 0600 /home/app/yigongbao-java-prod-8082/.env "$BACKUP/old-compose.env"
sudo install -m 0600 /home/app/yigongbao-java-prod-8082/docker-compose.prod.yml "$BACKUP/old-compose.yml"
printf '记录回退目录：%s\n' "$BACKUP"
```

**只调整医工宝后端上游。** 正式获准后，趁旧容器还在线，检查当前 `/etc/nginx/nginx.conf`，把 API、通知和设备路由的 `proxy_pass http://localhost:8082/…` 改为 `127.0.0.1:8082`，保留每条路径及斜杠。下载路由已使用 IPv4，无需修改。保留 80/443 的主站、8080 辅助站、8081 设备入口和已有前端目录、TLS。验收旧容器经新上游仍正常后再安排停写。

```bash
sudo install -m 0600 /etc/nginx/nginx.conf "$BACKUP/nginx.conf.before"
sudoedit /etc/nginx/nginx.conf
sudo diff -u "$BACKUP/nginx.conf.before" /etc/nginx/nginx.conf
# 有差异时 diff 返回 1。人工确认只改了预期上游后再执行：
sudo nginx -t && sudo systemctl reload nginx
```

用当前生产入口做一次基线检查，并记录结果。核对已有文件是否还引用 `aliyun-oss-1` 或 `local-plus-1`。可先在生产库以管理会话运行聚合查询：

```sql
SELECT platform, COUNT(*) AS files
FROM file_detail
WHERE is_deleted = 0
GROUP BY platform;
```

**原 `yigongbao_app-files` 卷约 1 GiB，切换前必须核实用途。** 有历史本地文件引用时，记录原下载 URL 和用途，最终停写后复制到新后端 `files/`，保持原 URL 或提供兼容代理。现网 OSS 凭据为空；若数据库仍有 OSS 引用，先查清其访问方式，不能靠切换默认平台自动修复历史文件。保留原卷。

## 3. 为原生 MySQL root 设置新强密码

旧容器实测 MySQL 8.0.46，应用使用 `root`。业务备份不会携带实例账号。上线前通过密码管理器为**原生 MySQL**生成至少 32 字符、含大小写字母、数字和符号的独立随机密码，保存在生产密钥库。新实例使用软件包初始化的本地 root，正式切换时为它设置新密码。不创建 `yigongbao` 应用账号，不导入旧 `mysql` 系统库。**不更改旧 Docker root 密码和旧 `.env`**，以便导出和回退。若目标为 8.4，旧 `default-authentication-plugin` 参数已移除；原生 root 使用 `caching_sha2_password` 并验证 TLS 认证。见 [MySQL 8.4 选项变更](https://dev.mysql.com/doc/mysqld-version-reference/en/optvar-changes-8-4.html) 和 [认证说明](https://dev.mysql.com/doc/refman/8.4/en/caching-sha2-pluggable-authentication.html)。

先在隔离实例验证同版本流程。正式操作在第 6 步启动原生 MySQL 后执行。若 RPM 已允许本地 socket 免密登录，执行第一条；若有临时密码，用第二条并在提示中输入临时密码。保持管理会话打开，直到在另一个终端验证新登录。

```bash
sudo env MYSQL_HISTFILE=/dev/null mysql --protocol=SOCKET -u root
# RPM 临时密码模式改用：
# sudo env MYSQL_HISTFILE=/dev/null mysql --protocol=SOCKET -u root -p
```

在 MySQL 会话核实这是新原生实例，检查 `3306`、回环绑定和本地 root 记录。在这个新实例执行 `ALTER USER`，用密码库中的新强密码替换占位符，按 SQL 字符串规则转义。

```sql
SELECT @@hostname, @@socket, @@port, VERSION(), @@bind_address;
SELECT User, Host, plugin FROM mysql.user WHERE User = 'root';
ALTER USER 'root'@'localhost' IDENTIFIED WITH caching_sha2_password BY '<原生 MySQL root 新强密码>';
```

另开终端验证两种登录，提示时输入新强密码。以 `CURRENT_USER()` 确认匹配本机账号；不创建 `root@'%'` 或放开公网端口。任一项不通过都停止。恢复业务库后再用同一 TCP 参数查询 `yigongbao.order_main`。

```bash
sudo mysql --protocol=SOCKET -u root -p -e 'SELECT CURRENT_USER(), @@socket, @@port;'
mysql --protocol=TCP --ssl-mode=REQUIRED -h 127.0.0.1 -P 3306 -u root -p \
  -e "SELECT CURRENT_USER(), @@port; SHOW SESSION STATUS LIKE 'Ssl_cipher';"
```

对生产目标库核对迁移记录，至少检查以下结构。字段存在是结构检查，**不能单凭这几列判断整份备份回填已经完成**，还需看迁移记录及回填结果。

```sql
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = 'yigongbao' AND (
  (TABLE_NAME = 'order_main' AND COLUMN_NAME = 'visual_model_remark') OR
  (TABLE_NAME = 'order_backup_receipt' AND COLUMN_NAME = 'backup_completeness') OR
  (TABLE_NAME = 'order_restore_session' AND COLUMN_NAME = 'manifest_schema_version')
);
```

本次必须完成由旧容器到本机原生 MySQL 的数据迁移，备份与恢复顺序见第 6 步。迁移清单由**本次发布版本和源库已执行记录**决定：只把恢复之后仍需执行的 SQL 放入本次发布目录。上面检查的两类结构来自此前演练，可以用于核对，但不构成所有版本固定要重跑的清单。

## 4. 安装 JAR，写入正式配置

在生产 SSH 会话定义目录。比较服务器端哈希与构建机结果后再执行安装。首次生产切换时旧 Docker 后端仍可运行，原生 unit 先不启动。以后原生更新时，先保存上一个 JAR、配置和 unit，安排受控重启，不覆盖唯一回退副本。

```bash
BACKEND=/home/app/yigongbao-native/yigongbao-native-java-8082
sha256sum "$HOME/yigongbao-release.jar"
sudo install -o root -g root -m 0644 "$HOME/yigongbao-release.jar" "$BACKEND/app.jar"
if ! sudo test -e "$BACKEND/runtime.env"; then
  sudo install -o root -g root -m 0600 /dev/null "$BACKEND/runtime.env"
fi
sudoedit "$BACKEND/runtime.env"
```

将下方键逐项写入 `runtime.env`。把所有尖括号占位符替换为实际值。原值可在受限的旧容器 inspect 文件或现有正式配置里比对。**不在聊天、工单或终端输出中粘贴密钥，也不要用 `source runtime.env`。** systemd 的环境文件不是 shell，配置必须给出最终值；对于含空格或特殊字符的值，按 systemd 的 `EnvironmentFile` 引号规则填写，并在上线前验证。若原生产某个可选项为空，填写 `KEY=`。

```dotenv
TZ=Asia/Shanghai
DB_HOST=127.0.0.1
DB_PORT=3306
DB_NAME=yigongbao
DB_USERNAME=root
DB_PASSWORD=<原生 MySQL root 新强密码，与第 3 步一致>
REDIS_HOST=127.0.0.1
REDIS_PORT=6379
REDIS_PASSWORD=<原线上值>
APP_SIGN_SECRET=<原线上值>
DEFAULT_PASSWORD=<原线上值>
MAIL_HOST=<原线上值>
MAIL_PORT=<原线上值>
MAIL_USERNAME=<原线上值>
MAIL_PASSWORD=<原线上值>
SMS_MOCK_REDIRECT_EMAIL=<原线上值>
COS_SECRET_ID=<原线上值>
COS_SECRET_KEY=<原线上值>
COS_REGION=<原线上值>
COS_BUCKET=<原线上值>
COS_DOMAIN=<原线上值>
LEGACY_DB_ENABLED=true
LEGACY_DB_DRIVER=<原线上值>
LEGACY_DB_URL=<原线上值>
LEGACY_DB_USERNAME=<原线上值>
LEGACY_DB_PASSWORD=<原线上值>
BACKUP_SHARED_HMAC_SECRET=<本地备份子系统当前生效的共享密钥原值>
```

生产 Docker 的 `.env` 和旧应用容器未设置 `BACKUP_SHARED_HMAC_SECRET`。本次原生发布从本地备份子系统**当前生效的配置**读取该值，原样写入医工宝生产的 `runtime.env`，不生成新值，也不修改备份端。不要使用主仓库的空示例文件或 `APP_SIGN_SECRET` 代替。现有值至少应有 32 字节；发布后以双方真实签名请求验证一致性。实际密钥不写入文档、日志或聊天。

旧 Compose 中的 `APP_VERSION` 仅用于选 Docker 镜像标签，原生运行不需要该变量，发布版本通过 JAR 对应的源码版本和 SHA256 管理。

保留现有 Redis DB 编号，仓库 prod 默认为 `0`；如现场不同，在环境文件设置 `SPRING_DATA_REDIS_DATABASE` 为现网编号。保留 prod JDBC 的字符集、排序规则、时区和会话设置；验收需确认 JDBC 能通过 TLS 使用 root 和新强密码。若需固定模式，在 `SPRING_DATASOURCE_URL` 写入完整生产连接串，并使用 `sslMode=REQUIRED`，不写入密码。不要套用演练的 `sslMode=DISABLED`。旧数据源连接串、驱动及认证不变，启动后以只读功能核验，不执行迁移任务。

接着创建正式覆盖文件。下方适用于**已确认无历史 OSS、本地存储引用**的 COS-only 部署。若仍有 OSS 引用，移除 OSS 禁用段，补入原 `OSS_ACCESS_KEY`、`OSS_SECRET_KEY`、`OSS_ENDPOINT`、`OSS_BUCKET`、`OSS_DOMAIN`。若需继续提供历史本地文件，不使用下面的 local 禁用段，改用生产原 URL、`path-patterns: /files/public/**` 和后端 `files/` 路径，并核对现网代理及访问权限。

```bash
BACKEND=/home/app/yigongbao-native/yigongbao-native-java-8082
sudo tee "$BACKEND/config/application-native-prod.yml" >/dev/null <<'YAML'
server:
  address: 127.0.0.1
  port: 8082
dromara:
  x-file-storage:
    default-platform: tencent-cos-1
    aliyun-oss:
      - platform: aliyun-oss-1
        enable-storage: false
    local-plus:
      - platform: local-plus-1
        enable-storage: false
yigongbao:
  backup:
    cos-deletion-enabled: false
YAML
sudo chmod 0644 "$BACKEND/config/application-native-prod.yml"
sudo stat -c '%a %U:%G %n' "$BACKEND/runtime.env"
sudo -u yigongbao-native test -r "$BACKEND/app.jar"
sudo -u yigongbao-native test -r "$BACKEND/config/application-native-prod.yml"
```

加载顺序为 JAR 基础配置、JAR 内 `application-prod.yml`、外部 `application-native-prod.yml`，由 systemd 环境变量提供实际参数。不要把演练 Profile 或工作目录下旧 `.env` 混入生产。核对运行变量要求如下，结果只显示未填写的键，不输出值：

```bash
BACKEND=/home/app/yigongbao-native/yigongbao-native-java-8082
sudo env LC_ALL=C awk -F= '
  /^[A-Z_][A-Z_0-9]*=/ {
    if (seen[$1]++) { print "duplicate: " $1; bad=1 }
    if ($0 ~ /=<[^>]+>$/) { print "placeholder: " $1; bad=1 }
    if ($1=="BACKUP_SHARED_HMAC_SECRET" && length(substr($0,index($0,"=")+1))<32) {
      print "invalid: BACKUP_SHARED_HMAC_SECRET must be at least 32 bytes"; bad=1
    }
  }
  END {
    n=split("DB_HOST DB_PORT DB_NAME DB_USERNAME DB_PASSWORD REDIS_HOST REDIS_PORT REDIS_PASSWORD APP_SIGN_SECRET DEFAULT_PASSWORD MAIL_HOST MAIL_PORT MAIL_USERNAME MAIL_PASSWORD COS_SECRET_ID COS_SECRET_KEY COS_REGION COS_BUCKET COS_DOMAIN LEGACY_DB_ENABLED LEGACY_DB_DRIVER LEGACY_DB_URL LEGACY_DB_USERNAME LEGACY_DB_PASSWORD BACKUP_SHARED_HMAC_SECRET", keys, " ")
    for(i=1;i<=n;i++) if (!seen[keys[i]]) { print "missing: " keys[i]; bad=1 }
    if (bad) exit 1
  }' "$BACKEND/runtime.env"
```

## 5. 注册 systemd，先验证配置

生产 JAR 使用 `-Xms2g -Xmx4g -XX:MaxDirectMemorySize=512m`。JVM 可以随负载把堆从初始 2 GiB 扩到 4 GiB，垃圾回收负责回收不再使用的对象。**4 GiB 上限固定，系统不会在整机内存紧张时自动替你把上限调低**。Java 进程还要分配直接缓冲区、线程栈和元空间，实际内存可能超过 4 GiB；不要把 systemd 的 `MemoryMax` 限成 3 或 4 GiB。参见 [Java 21 参数说明](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html)。

生产主机约 7.4 GiB RAM、无 Swap，旧容器内存单点约 3 GiB，原生 4 GiB 堆下的峰值尚未验证。隔离压测时同时观察 `free -h` 的 `available`、Java 服务的 `MemoryPeak`、MySQL 和 Redis 峰值及内核 OOM 日志；覆盖文件处理、导出等实际高负载。余量不足先扩容，不把堆降到 3 GiB。旧库数据卷约 15 GiB，另有约 1 GiB 旧本地文件和恢复临时空间，切换前核查磁盘容量。

```bash
sudo tee /etc/systemd/system/yigongbao-native.service >/dev/null <<'UNIT'
[Unit]
Description=Yigongbao production backend
Wants=network-online.target
After=network-online.target mysqld.service redis-yigongbao.service
Requires=mysqld.service redis-yigongbao.service

[Service]
Type=simple
User=yigongbao-native
Group=yigongbao-native
WorkingDirectory=/home/app/yigongbao-native/yigongbao-native-java-8082
Environment=SPRING_PROFILES_ACTIVE=prod,native-prod
Environment=SPRING_CONFIG_ADDITIONAL_LOCATION=file:/home/app/yigongbao-native/yigongbao-native-java-8082/config/
EnvironmentFile=/home/app/yigongbao-native/yigongbao-native-java-8082/runtime.env
ExecStart=/usr/bin/java -Djava.awt.headless=true -Xms2g -Xmx4g -XX:MaxDirectMemorySize=512m -jar /home/app/yigongbao-native/yigongbao-native-java-8082/app.jar
Restart=on-failure
RestartSec=5
MemoryAccounting=yes
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=read-only
ReadWritePaths=/home/app/yigongbao-native/yigongbao-native-java-8082/logs /home/app/yigongbao-native/yigongbao-native-java-8082/files
UMask=0027

[Install]
WantedBy=multi-user.target
UNIT
sudo systemctl daemon-reload
# 原生数据服务仍屏蔽时，完整依赖检查等第 6 步解除屏蔽后执行。
```

选择与系统匹配的依赖名，单位文件写完先不启动。后端用 systemd 启停，无需另写脚本。日志目录为后端的 `logs/`，Logback 按级别写文件，每日及每 10 MB 分片，保留 7 个日期周期，控制台输出用 `sudo journalctl -u yigongbao-native` 查看。

## 6. 停写、导出、恢复并切换三个服务

执行前确认：已在隔离实例用**与生产目标相同的 MySQL RPM、Redis 7.4.9 和 Java 参数**验证恢复、登录和容量；已实测旧 MySQL 通过宿主机端口或容器内 socket 可导出、旧 Redis 原密码可登录；已记录三个旧容器的重启策略；已进入维护窗口并阻止其他写入方（含设备、定时任务、备份客户端和人工操作）。不在停机后才尝试修改源库授权。验收期间，通过现有入口的维护或访问控制机制限制到验收人员。没有可靠停写手段时不要切换。

以下在同一个 OpenCloudOS 9.4 的 SSH Bash 终端执行。备份路径填第 2 步记录的路径。目标 MySQL 和 Redis 配置见 [基础环境](README.md#已有生产服务器)。

```bash
read -r -p '第 2 步保存的回退目录（绝对路径）: ' BACKUP
sudo test -d "$BACKUP"
MYSQL_UNIT=mysqld.service
REDIS_UNIT=redis-yigongbao.service
REDIS_CLI=/usr/local/redis-7.4.9/bin/redis-cli
REDIS_CHECK=/usr/local/redis-7.4.9/bin/redis-check-rdb
SRC_MYSQL_PORT=3308
SRC_REDIS_PORT=6379
```

**先停旧 Java，暂留源 MySQL 与 Redis 供导出。** 下方源端口以第 2 步实测值为准。备份不得与应用账号共用管理权限，MySQL 和 Redis 密码都在工具提示时输入，不出现在命令或日志中。

```bash
sudo docker stop yigongbao-app
sudo ss -lntp 'sport = :8082'
DB_ADMIN=root
mysql --protocol=TCP -h 127.0.0.1 -P "$SRC_MYSQL_PORT" -u "$DB_ADMIN" -p -D yigongbao \
  -e "SELECT @@hostname, @@version, @@sql_mode, DATABASE(); SELECT COUNT(*) AS tables_in_db FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE'; SELECT COUNT(*) AS orders FROM order_main; SELECT COUNT(*) AS production_records FROM production_record;"
sudo bash -c 'set -euo pipefail; umask 077; mysqldump --protocol=TCP -h 127.0.0.1 -P "$3" -u "$2" -p --single-transaction --no-tablespaces --set-gtid-purged=OFF --routines --events --triggers yigongbao | gzip > "$1/yigongbao-before.sql.gz"; gzip -t "$1/yigongbao-before.sql.gz"; sha256sum "$1/yigongbao-before.sql.gz" > "$1/yigongbao-before.sql.gz.sha256"' bash "$BACKUP" "$DB_ADMIN" "$SRC_MYSQL_PORT"
sudo "$REDIS_CLI" -h 127.0.0.1 -p "$SRC_REDIS_PORT" --askpass INFO keyspace
sudo "$REDIS_CLI" -h 127.0.0.1 -p "$SRC_REDIS_PORT" --askpass CONFIG GET appendonly appendfsync databases maxmemory maxmemory-policy
sudo bash -c 'umask 077; exec "$3" -h 127.0.0.1 -p "$2" --askpass --rdb "$1/redis-before.rdb"' bash "$BACKUP" "$SRC_REDIS_PORT" "$REDIS_CLI"
sudo "$REDIS_CHECK" "$BACKUP/redis-before.rdb"
sudo bash -c 'umask 077; sha256sum "$1/redis-before.rdb" > "$1/redis-before.rdb.sha256"' bash "$BACKUP"
```

记录源库表数、关键行数和 Redis 各 DB 的键统计。用同一管理连接核对源实例 `@@version`、`@@sql_mode`、字符集和排序规则。在源 Redis 检查 `INFO persistence`、`CONFIG GET appendonly appendfsync databases maxmemory maxmemory-policy`，将需要保留的设置同步至目标。MySQL 导出失败、Redis RDB 无法校验、源实例身份不符，均在此停止。不要用演练备份替代。

若旧 root 不允许从宿主机映射端口登录，可改用容器内的 MySQL 本地登录。此备用方式仅用于**另行授权的正式迁移**。先在停机前验证容器保留的 `MYSQL_ROOT_PASSWORD` 仍可登录，并从同一连接记录关键行数。下方不打印密码，压缩备份只落到宿主机的 root 回退目录。两种导出方式择一执行。

```bash
sudo docker exec yigongbao-mysql sh -ec 'test -n "$MYSQL_ROOT_PASSWORD"; export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysql --protocol=SOCKET -u root -D yigongbao -e "SELECT VERSION(), DATABASE(); SELECT COUNT(*) FROM order_main; SELECT COUNT(*) FROM production_record;"'
sudo bash -c 'set -euo pipefail; umask 077; docker exec yigongbao-mysql sh -ec '"'"'test -n "$MYSQL_ROOT_PASSWORD"; export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; exec mysqldump --protocol=SOCKET -u root --single-transaction --no-tablespaces --set-gtid-purged=OFF --routines --events --triggers yigongbao'"'"' | gzip > "$1/yigongbao-before.sql.gz"; gzip -t "$1/yigongbao-before.sql.gz"; sha256sum "$1/yigongbao-before.sql.gz" > "$1/yigongbao-before.sql.gz.sha256"' bash "$BACKUP"
```

如果此时只停止了旧 Java，且两项旧数据服务仍正常、目标库尚未接流量，按回退流程中止本次切换，可直接恢复旧 Java 并核对原入口，无需停止或重启旧 MySQL、Redis。

**备份通过后停旧 MySQL、Redis。** 保留容器、卷、Compose 和环境文件用于回退。三个旧容器的原重启策略应已经记录，切换期间禁用自动重启以免抢占端口。

```bash
sudo docker update --restart=no yigongbao-app yigongbao-mysql yigongbao-redis
sudo docker stop yigongbao-mysql yigongbao-redis
sudo ss -lntp | grep -E ':(3306|3308|6379|8082) ' || true
```

这些端口应无待切换的服务占用。有残留监听则先查明来源。**先启动原生 MySQL，再按第 3 步核实本机实例并设置新强密码，验证 socket 和 TCP 登录后才恢复。**

```bash
sudo systemctl unmask "$MYSQL_UNIT"
sudo systemctl start "$MYSQL_UNIT"
```

完成第 3 步后再执行下列命令。凡提示输入原生 MySQL 密码，均使用新强密码。

```bash
sudo mysql --protocol=SOCKET -u root -p -e 'SELECT @@hostname, @@socket, @@port, VERSION(), @@bind_address, @@mysqlx_bind_address, @@sql_mode; SHOW DATABASES;'
# 仅对全新原生实例执行；已有同名库时停止并检查，不覆盖。
sudo sha256sum -c "$BACKUP/yigongbao-before.sql.gz.sha256" &&
sudo mysql --protocol=SOCKET -u root -p -e 'CREATE DATABASE yigongbao CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;' &&
sudo bash -c 'set -euo pipefail; gzip -dc "$1/yigongbao-before.sql.gz" | mysql --protocol=SOCKET -u root -p --default-character-set=utf8mb4 -D yigongbao' bash "$BACKUP" &&
sudo mysql --protocol=SOCKET -u root -p -D yigongbao -e "SELECT COUNT(*) AS tables_in_db FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE'; SELECT COUNT(*) AS orders FROM order_main; SELECT COUNT(*) AS production_records FROM production_record;"
```

与源数据核对表数、关键行数，检查存储过程、视图和事件的 `DEFINER` 是否在新实例有效。按第 3 步用 `runtime.env` 中的现有账号和密码验收，不在这里创建或替换账号。验证失败先停下。旧容器数据保持原样。

### 从发布目录依次执行待应用的 SQL

**恢复最新备份就是业务库初始化。** 备份单独保存在回退目录中，不放进下面的 SQL 队列。旧 `ddl.sql` 和 `init.sql` 不参与生产恢复，也不要对已恢复的业务库再次跑建库种子脚本。

1. 在构建机新建 `yigongbao-release-sql/`，只放本次核准、源库尚未执行且目标版本需要执行的 SQL。用三个数字加连字符表示依赖顺序，例如 `010-backup-module.sql`、`020-model-remark.sql`。文件数和名称由发布决定，这两个只是示例。不要把整个历史 migration 目录或汇总脚本的子脚本一起复制进去。
2. 审查每份 SQL 是针对业务库 `yigongbao` 的变更，检查是否有 `USE`、写死的库名前缀、全局操作或外部依赖。需要先预览、复核数据再另行启用写入的维修脚本，不放进这批自动执行队列。
3. 在该目录的父目录用 PowerShell 上传。每次发布使用一个全新上传目录；同名远端目录如已存在，先核对并另选新目录，避免混入上次脚本。

```powershell
$target = Read-Host '已核实的生产 SSH 目标，格式 用户@主机'
scp -r ./yigongbao-release-sql "${target}:~/"
if ($LASTEXITCODE -ne 0) { throw 'SQL upload failed' }
```

在服务器把上传内容复制到本次发布专用的 root 目录。这里的 `BACKUP` 是第 2 步创建、第 6 步填写的回退目录路径。若本次没有待执行脚本，仅建立空的 `sql/`，跳过下面的复制。

```bash
sudo install -d -o root -g root -m 0700 "$BACKUP/sql"
sudo bash -c 'umask 077; cp -R -P "$1/." "$2/sql/"' bash "$HOME/yigongbao-release-sql" "$BACKUP"
```

先以 `plan` 模式核对文件名、顺序和 SHA256，并与已审查的发布包比对。确认原生库已从最新备份恢复、源库与目标库身份已核实、应用仍停止写入后，把首行的 `plan` 改为 `apply`，原样执行整个代码块。每次提示输入原生 MySQL root 新强密码。编号必须唯一。第一份失败即停止，单个文件中的 MySQL DDL 仍可能已提交。

```bash
sudo bash -s -- plan "$BACKUP" <<'BASH'
set -euo pipefail
export LC_ALL=C
umask 077
mode=$1
release_dir=$2
case "$mode" in plan|apply) ;; *) exit 2 ;; esac
cd "$release_dir/sql"
shopt -s nullglob dotglob
files=(*)
if (("${#files[@]}" == 0)); then
  echo '本次没有待执行 SQL'
  exit 0
fi
declare -A seen
for file in "${files[@]}"; do
  if [[ ! -f "$file" || -L "$file" || ! "$file" =~ ^[0-9]{3}-[A-Za-z0-9][A-Za-z0-9._-]*\.sql$ ]]; then
    printf '无效的发布文件：%s\n' "$file" >&2
    exit 1
  fi
  prefix=${file%%-*}
  if [[ ${seen[$prefix]+used} ]]; then
    printf '重复编号：%s\n' "$prefix" >&2
    exit 1
  fi
  seen[$prefix]=1
  sha256sum -- "$file"
done
[[ "$mode" == apply ]] || exit 0

mysql_cmd=(mysql --protocol=SOCKET -u root -p --default-character-set=utf8mb4 -D yigongbao)
"${mysql_cmd[@]}" -e 'SELECT DATABASE(), @@hostname, @@port;'
log_dir="$release_dir/migration-run"
if ! mkdir -m 0700 "$log_dir"; then
  echo '此发布已有执行记录，先核对状态，禁止直接重跑' >&2
  exit 1
fi
for file in "${files[@]}"; do
  sha256sum -- "$file" >> "$log_dir/checksums.txt"
  printf 'START\t%s\t%s\n' "$(date -Is)" "$file" >> "$log_dir/status.tsv"
  if "${mysql_cmd[@]}" < "$file" > "$log_dir/$file.log" 2>&1; then
    printf 'OK\t%s\t%s\n' "$(date -Is)" "$file" >> "$log_dir/status.tsv"
    printf '完成：%s\n' "$file"
  else
    printf 'FAIL\t%s\t%s\n' "$(date -Is)" "$file" >> "$log_dir/status.tsv"
    printf '执行中止，查看：%s\n' "$log_dir/$file.log" >&2
    exit 1
  fi
done
BASH
```

检查 `$BACKUP/migration-run/status.tsv` 和每份 SQL 的日志，再做本次发布规定的结构、行数和业务校验。退出码为 0 只代表 SQL 执行成功，脚本若返回 `NEEDS_REVIEW` 等业务状态，仍要处理。例如 COS 回填出现该状态时，应核对真实 Bucket 并保持 COS 删除关闭。失败时保留日志，查清已提交改动，再决定恢复整份备份还是制作单独的后续变更批次。不要删除执行记录后盲目重跑。

**再恢复原生 Redis 7.4.9**。先确认 `/etc/redis-yigongbao/redis.conf` 中是 `appendonly no`，让首次启动从 RDB 加载；目标目录若已有 RDB 或 AOF，先查明来源，不能覆盖。检查版本、校验和与文件头后再恢复。

```bash
REDIS_DIR=/var/lib/redis-yigongbao
/usr/local/redis-7.4.9/bin/redis-server --version | grep -F 'v=7.4.9' &&
sudo sha256sum -c "$BACKUP/redis-before.rdb.sha256" &&
test "$(sudo head -c 9 "$BACKUP/redis-before.rdb")" = REDIS0012 &&
sudo "$REDIS_CHECK" "$BACKUP/redis-before.rdb" &&
sudo test ! -e "$REDIS_DIR/dump.rdb" &&
sudo test ! -e "$REDIS_DIR/appendonlydir" &&
sudo install -o yigongbao-redis -g yigongbao-redis -m 0600 "$BACKUP/redis-before.rdb" "$REDIS_DIR/dump.rdb" &&
sudo systemctl start "$REDIS_UNIT"
"$REDIS_CLI" -h 127.0.0.1 -p 6379 --askpass PING
"$REDIS_CLI" -h 127.0.0.1 -p 6379 --askpass INFO keyspace
```

返回 `PONG` 后对比源键统计，允许自然到期的键减少。当前生产 Compose 启用 AOF。若源实例确实启用，在新实例生成 AOF 后再持久化该设置：

```bash
"$REDIS_CLI" -h 127.0.0.1 -p 6379 --askpass CONFIG SET appendonly yes
"$REDIS_CLI" -h 127.0.0.1 -p 6379 --askpass INFO persistence
```

等待确认 `aof_enabled:1`、`aof_rewrite_in_progress:0`、`aof_rewrite_scheduled:0`、`aof_last_bgrewrite_status:ok`。在服务实际 Redis 配置文件中持久写入 `appendonly yes` 和核对过的 `appendfsync`，重启原生 Redis，复查 `PING`、`INFO keyspace` 和持久化状态。源未启用 AOF 则保持源策略。新 Redis 未通过重启验证前，不启动应用。参见 [Redis 持久化文档](https://redis.io/docs/latest/operate/oss_and_stack/management/persistence/)。

```bash
sudo systemctl restart "$REDIS_UNIT"
"$REDIS_CLI" -h 127.0.0.1 -p 6379 --askpass PING
"$REDIS_CLI" -h 127.0.0.1 -p 6379 --askpass INFO keyspace
sudo systemctl is-active "$MYSQL_UNIT" "$REDIS_UNIT"
sudo systemd-analyze verify /etc/systemd/system/yigongbao-native.service
```

需要迁移原本地文件且已确认旧容器数据在 `/app/files` 时，在停写后复制并授予原生应用用户权限，保留原卷。按第 4 步配置原 URL 后再启服务：

```bash
BACKEND=/home/app/yigongbao-native/yigongbao-native-java-8082
sudo docker cp yigongbao-app:/app/files/. "$BACKEND/files/"
sudo chown -R yigongbao-native:yigongbao-native "$BACKEND/files"
```

启动 JAR，等待日志显示启动完成和两个正确的 Profile。进程 active 只表示已启动，仍要检查业务结果：

```bash
sudo systemctl start yigongbao-native
for attempt in $(seq 1 40); do
  if curl -fsS --max-time 2 'http://127.0.0.1:8082/api/system/config/key?key=captcha.cooldown.seconds' >/dev/null 2>&1; then
    break
  fi
  sleep 1
done
sudo systemctl status yigongbao-native --no-pager
sudo journalctl -u yigongbao-native -n 100 --no-pager
sudo ss -lntp 'sport = :8082'
sudo systemctl show yigongbao-native -p MemoryCurrent -p MemoryPeak -p MemoryMax
free -h
curl -fsS --max-time 10 'http://127.0.0.1:8082/api/system/config/key?key=captcha.cooldown.seconds' \
  | python3 -c 'import json,sys; r=json.load(sys.stdin); assert r["code"]==200; print("backend API OK")'
```

发布域名以现场 Nginx 为准，下面是已知生产域名的验证示例。原 8082 upstream 可用且配置没改时无需重载 Nginx。若确实改了 upstream，先验证配置，再重载。

```bash
curl -fsS --max-time 10 -o /dev/null -w 'home HTTP %{http_code}\n' https://view.yigongbao.com.cn/
curl -fsS --max-time 10 'https://view.yigongbao.com.cn/yi/system/config/key?key=captcha.cooldown.seconds' \
  | python3 -c 'import json,sys; r=json.load(sys.stdin); assert r["code"]==200; print("nginx API OK")'
```

用批准的测试账号完成 PC/H5 登录、订单分页和详情、COS 历史文件下载、上传一个测试文件并清理、通知 WebSocket，以及旧医工宝只读查询。用备份子系统发起一项经批准的只读签名请求验证机器接口。若生产仍用设备入口，验证设备握手。检查 Java 与 Nginx 日志，无新的相关错误再结束停写窗口。记录实际成功项、未验证项、版本和回退目录。确认回退点仍有效后再执行 `sudo systemctl enable yigongbao-native`。三个旧容器都应保持停止且禁止自动重启。Nginx 保持运行，Java、MySQL 和 Redis 的原生 unit 在验收通过后开启自启。

```bash
sudo docker update --restart=no yigongbao-app yigongbao-mysql yigongbao-redis
sudo systemctl enable "$MYSQL_UNIT" "$REDIS_UNIT" yigongbao-native
sudo systemctl is-active yigongbao-native "$MYSQL_UNIT" "$REDIS_UNIT" nginx
sudo ss -lntp | grep -E ':(3306|33060|6379|8082) '
sudo docker ps --format '{{.Names}}'
```

最终确认三个旧容器均未运行，且 Java、MySQL、Redis 的监听地址为回环。

## 7. 回退

**新栈尚未接收正式写入时**，可以恢复切换前的三个 Docker 容器和未改动的旧卷。先停新 Java，再停并禁用原生 Redis、MySQL，确认 6379、8082 和旧 MySQL 映射端口均释放。启动旧 MySQL、Redis 并确认通过旧连接读取正确库和键后，再启动旧 Java。变量沿用第 6 步，换终端时须先重设。

```bash
sudo systemctl disable --now yigongbao-native "$REDIS_UNIT" "$MYSQL_UNIT"
sudo ss -lntp | grep -E ':(3306|3308|6379|8082) ' || true
sudo docker start yigongbao-mysql yigongbao-redis
sudo docker ps --filter name=yigongbao-mysql --filter name=yigongbao-redis
# 确认两项旧服务已就绪后：
sudo docker start yigongbao-app
curl -fsS --max-time 10 'https://view.yigongbao.com.cn/yi/system/config/key?key=captcha.cooldown.seconds' \
  | python3 -c 'import json,sys; assert json.load(sys.stdin)["code"]==200; print("rollback API OK")'
```

按第 2 步记录逐个恢复旧容器的重启策略。现场盘点三个容器均为 `unless-stopped`，以切换当天保存的记录为准。若需还原 Nginx 上游，从 `$BACKUP/nginx.conf.before` 恢复本次备份的配置，先验证再重载，继续检查现网入口、登录及订单读取。

**新栈已发生正式写入时**，旧容器的数据已落后。先关闭写入入口，备份原生 MySQL 和 Redis 的当前状态，明确新旧版本兼容性与数据差异。由负责人确认回迁或数据补偿方案后再恢复旧栈，不能直接切回旧卷而丢弃新数据。保留所有备份、旧卷和原生数据目录直至确认回退窗口结束。
