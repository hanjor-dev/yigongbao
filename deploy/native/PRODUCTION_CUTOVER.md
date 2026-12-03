# 医工宝生产环境正式切换操作手册

**适用范围**　将 `81.70.104.108` 上的 Java、MySQL、Redis 从 Docker 迁至宿主机 systemd。MySQL 使用负责人在最终停写后手动导出的全量 SQL；Redis 使用独立空目录首次启动。Nginx 持续服务。默认沿用线上 PC/H5；发布单包含前端版本时才更换对应静态文件。

**授权与执行顺序**　本文是操作说明。只读权限仅覆盖现场核查。生产预装、上传与写配置须由负责人明确授权；停机及切流另行授权。下文 Bash 示例供正式授权后的生产 root 会话使用，PowerShell 在本地构建机执行，SQL 在明确选定的实例执行。每个代码块单独执行并核对结果；任一步出错，停在当前步骤。

| 时间 | 执行位置 | 结束标志 |
|---|---|---|
| 排期前 | 本地执行 3.1 构建；隔离机验证相同版本的恢复、内存峰值和耗时；完成 1.1 的窗口准备 | 已记录版本、产物哈希、SQL 候选清单、恢复空间、预计停机和最晚回退时间 |
| 取得预装授权后 | 在旧栈运行时做 **2.1–2.2、3.2 的预置部分** | 三个原生 unit 均未启动，旧容器仍健康 |
| 取得停机授权后 | **1.2–1.3 → 2.3–2.4 → 3.3–3.4** | 数据对账、业务验收完成，负责人确认后开放写入 |
| 中止或验收失败 | 按 **3.5** 选择对应回退点 | 记录数据去向、实际恢复的版本和入口验收结果 |

## 1. 原 Docker 容器服务的停机

### 1.1 确认维护窗口与回退点

2026-11-28 现场只读盘点为 OpenCloudOS 9.4 x86_64、4 核、7.4 GiB RAM、无 Swap，根盘可用约 **38 GiB**。`/home/app` 与 `/var/lib` 共用根盘；旧 MySQL 卷约 **28 GiB**，应用文件卷约 **1001 MiB**。切换当天重新核对。按隔离恢复实测核算新增的数据文件、索引、临时空间、日志和上传的 SQL；余量不足应先解决容量。旧卷已经占用的空间不能作为可用空间。

1. 在发布记录填写负责人、验收人、窗口起止、最晚回退时间、三个项目实际发布的提交号、目标 MySQL RPM、产物 SHA256、备份位置及是否发布 PC/H5。确定维护入口如何只放行验收人员；覆盖设备、备份客户端、人工直连、后台及数据库定时任务等写入方。
2. 核对旧目录 `/home/app/yigongbao-java-prod-8082`。记录三个容器的名称、镜像 ID、挂载和各自的重启策略。现场均为 `unless-stopped`。旧 Compose、环境文件和容器原件保存在 root 专用回退目录，操作见[原发布手册第 2 节](RELEASE_RUNBOOK.md)。不要将配置值贴入发布记录。
3. 提前验证负责人能通过批准的连接导出**旧实例**，确认 MySQL 映射为宿主机 `3308 → 3306`。记录源版本、排序规则、SQL 模式、事件调度状态、存储对象及部署所需的原凭据。以 `file_detail` 按有效记录的 `platform` 聚合，查明历史本地文件、OSS 和 COS 引用，选好可验收的旧下载链接。
4. 确定本地操作机的 SSH 配置对 ssh、scp 和 SQL 上传脚本均生效。目标 ED25519 指纹应与通过云控制台核实的记录一致；此前本机专用信任文件为 `~/.ssh/known_hosts.yigongbao-prod`。使用专用 SSH 别名时，配置 `HostName 81.70.104.108`、`User root`、`UserKnownHostsFile` 指向该文件，并启用 `StrictHostKeyChecking yes`。指纹不符先重新核实。

### 1.2 停写、停旧 Java，由负责人导出最终 MySQL

**进入维护窗口并确认所有写入方已封住，再停旧 Java。** 此时旧 MySQL 和 Redis 继续运行。保留三个旧容器、卷和现有 Nginx。

```bash
docker stop yigongbao-app
docker inspect -f '{{.State.Status}}' yigongbao-app
ss -lnt 'sport = :8082'
```

应看到旧 Java 为 `exited`，8082 无监听。导出前复核外部定时任务均已暂停；若旧 MySQL 有会写业务库的启用事件，由获准的数据库操作人记录原调度状态并暂停相应调度，确认已运行的事件及在途写事务已结束。在旧实例选择 `yigongbao`，记录下列查询结果；恢复后用同一查询复核。

```sql
SELECT @@hostname, @@port, VERSION(), DATABASE();
SELECT COUNT(*) AS base_tables FROM information_schema.tables
 WHERE table_schema='yigongbao' AND table_type='BASE TABLE';
SELECT COUNT(*) AS orders FROM yigongbao.order_main;
SELECT COUNT(*) AS records_total FROM yigongbao.production_record;
```

负责人用已验证的工具手动导出 `yigongbao` 的结构、数据、视图、触发器、过程、函数和事件。导出使用 UTF-8，范围仅限业务库；选用**由本手册单独建目标库**的导出格式。确认导出正常结束、文件非空、无导出错误、无重定向到其他库或操作系统库的语句。记录时间、文件长度和 SHA256。窗口前取得的演练副本不能代替这份停写后的最终副本。

把最终备份保存在构建工作区之外、仅操作人可读的受限目录。核对本地 SHA256 后，通过已验证 SSH 将这一个文件传入服务器本次 root 独占的回退目录（目录 0700，SQL 0600），再用 `sha256sum` 对照本机结果。

```powershell
# 本机受限归档中的最终恢复点
$snapshot = Get-Item -LiteralPath (Read-Host '输入本次最终恢复点的完整路径')
if ($snapshot.PSIsContainer -or $snapshot.Length -eq 0) { throw '恢复点必须是非空文件' }
Get-FileHash -Algorithm SHA256 -LiteralPath $snapshot.FullName
```

### 1.3 封存旧栈并释放端口

只有在最终 SQL 的来源、哈希、对账基线及源库导出完整性均已确认后执行。Redis 免导出，旧卷随容器保留。源 MySQL 导出失败且目前仅停止旧 Java 时，按 3.5 的第一种情况处理。

```bash
docker update --restart=no yigongbao-app yigongbao-mysql yigongbao-redis
docker stop yigongbao-mysql yigongbao-redis
docker inspect -f '{{.Name}} {{.State.Status}} {{.HostConfig.RestartPolicy.Name}}' \
  yigongbao-app yigongbao-mysql yigongbao-redis
ss -lntp | grep -E ':(3306|33060|3308|6379|8082) ' || true
```

预期三个容器均为 `exited no`，待接管端口无监听。有残留先查明来源。整个回退窗口保留原容器和卷，不执行 `compose down`、卷清理或 Docker 清理。

## 2. 原生基础环境的部署与配置（JDK、MySQL、Redis）

### 2.1 预装 JDK 21、字体和 MySQL

**本节及 2.2 可提前完成。** 对照[基础环境文档的“已有生产服务器”](README.md)执行已核准包的安装和用户创建步骤。仅使用生产章节。安装前确认包管理器拟操作的包、数据目录现状和磁盘；已有非空目标目录须先查清用途。

| 组件 | 配置和交付检查 |
|---|---|
| JDK | 安装 `java-21-konajdk-headless`、`fontconfig`、`google-noto-sans-cjk-ttc-fonts`，检查 `/usr/bin/java -version` 为 21、`fc-list :lang=zh` 有结果。准备 `curl python3 tar gzip`；Maven 和 Node 在构建机使用。 |
| MySQL | 源版本 8.0.46。选用已验证的 MySQL 8 完整 RPM 版本；若采用 8.4，先在隔离实例验证恢复、原密码策略、TLS/JDBC 登录和对象 DEFINER。安装前 `systemctl mask mysqld.service`，装好服务端、`mysql` 与 `mysqldump` 客户端后核对版本及 `masked` 状态。 |
| 独立数据目录 | 目标使用核准的原生 MySQL 数据目录（RPM 常见为 `/var/lib/mysql`）；严禁指向 Docker 的 `yigongbao_mysql-data`。旧库宿主机入口为 3308，新库为回环 3306。 |
| Java 用户与目录 | 建立系统用户/组 `yigongbao-native`。基目录 `/home/app/yigongbao-native` 为 root 管理，后端目录 `yigongbao-native-java-8082` 及其 `config/` 为 `root:yigongbao-native 0750`，`logs/`、`files/` 为应用用户所有、权限 0750。实测应用用户可穿越父目录并写入这两个子目录。 |

MySQL 配置写入 `/etc/my.cnf.d/99-yigongbao.cnf`。下列 SQL 模式按源端实测核准后采用；8.4 不复制旧认证插件参数。

```ini
[mysqld]
port=3306
bind-address=127.0.0.1
mysqlx-bind-address=127.0.0.1
character-set-server=utf8mb4
collation-server=utf8mb4_unicode_ci
sql-mode=STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION
```

若有启用的 MySQL 事件，恢复和对账期间在**新实例**保持 `event_scheduler=OFF`，记录源值及获准恢复调度的时点，避免双写或提前改变行数。

### 2.2 预装 Redis 7.4.9，配置空目录启动

在匹配的 OpenCloudOS x86_64 隔离环境准备运行包，按[基础环境的固定版本安装步骤](README.md)核对独立保存的 SHA256，将程序安装至 `/usr/local/redis-7.4.9/bin/`。创建系统用户/组 `yigongbao-redis`，目录 `/etc/redis-yigongbao` 为 `root:yigongbao-redis 0750`，数据目录 `/var/lib/redis-yigongbao` 属于运行用户，权限 0750。本次使用独立空目录，遇到已有文件先查来源。

配置文件 `/etc/redis-yigongbao/redis.conf` 采用以下内容，权限 `root:yigongbao-redis 0640`。写入真实 Redis 原密码时按 Redis 引号规则转义；核对并补齐生产使用的 `appendfsync`、数据库数量、内存上限和淘汰策略。

```conf
bind 127.0.0.1
port 6379
protected-mode yes
daemonize no
logfile ""
dir /var/lib/redis-yigongbao
appendonly yes
requirepass "<生产 Redis 原密码>"
```

按基础环境文档创建 `/etc/systemd/system/redis-yigongbao.service`，以 `yigongbao-redis` 执行 `/usr/local/redis-7.4.9/bin/redis-server /etc/redis-yigongbao/redis.conf`，设置 `Restart=on-failure` 和 `ReadWritePaths=/var/lib/redis-yigongbao`。首次启动直接使用 AOF，跳过原发布手册的全部 RDB 导入导出步骤。

**预装放行检查**　完成本节后转 3.2 预置应用。在三个 unit 均已就位后，运行 `systemctl daemon-reload` 载入单元，检查原生三个服务均未运行、未开启自启，旧三个容器均健康且仍占原端口。至此结束预装。旧 Redis、Java 分别占用全部地址的 6379、8082，改绑回环也会冲突；旧 MySQL 映射 3308，虽与 3306 不重叠，仍按窗口启动以控制内存、I/O 和误连风险。

### 2.3 窗口内启动 MySQL，恢复最终快照与批准的增量

1. 完成 1.3 后，执行 `systemctl unmask mysqld.service`、`systemctl start mysqld.service`。按所选 RPM 的初始认证方式通过本机 socket 登录，核实 `@@datadir`、`@@socket`、`@@port`、版本、本地 root 和监听地址。在**新实例**为 `root@localhost` 设置现网 Java 使用的数据库原密码，保留管理会话，另开终端验证 socket 和 `127.0.0.1:3306` 的 TCP/TLS 登录。操作示例见[原发布手册第 3 节](RELEASE_RUNBOOK.md)。
2. 检查目标实例没有同名业务库，确认 SQL 哈希、库范围和文件名与 1.2 记录一致。下例在生产交互 Bash 执行，密码在提示时输入。已有同名库或上次导入中断时应停止，不覆盖、不接续重跑。

```bash
read -r -p '最终 00 SQL 在 root 受限目录中的绝对路径: ' SNAPSHOT
read -r -p '本地发布记录中的最终 SQL SHA256: ' EXPECTED
[[ "$SNAPSHOT" = /* && -s "$SNAPSHOT" && "$EXPECTED" =~ ^[A-Fa-f0-9]{64}$ ]] &&
printf '%s  %s\n' "${EXPECTED,,}" "$SNAPSHOT" | sha256sum -c - &&
mysql --protocol=SOCKET -u root -p -e 'CREATE DATABASE yigongbao CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci' &&
mysql --protocol=SOCKET -u root -p --default-character-set=utf8mb4 --binary-mode -D yigongbao < "$SNAPSHOT"
```

3. 导入返回成功后，重复 1.2 的查询，对比基础表数、订单和生产记录行数，另查视图、触发器、例程、事件和 DEFINER。**对账通过后才执行增量**，避免将增量产生的差异误判为导入缺失。
4. 按[当前增量清单](../../update_deploy_sql/README.md)及目标库执行记录确定尚缺编号。用 `upload-release-sql.ps1 -Target <SSH别名> -Mode upgrade -Numbers <编号数组>` 上传，再在唯一暂存目录运行 `bash run-release-sql.sh upgrade plan yigongbao` 比对 SHA256。条件满足后才运行对应的 `upgrade apply`，核对 `migration-run/status.tsv` 与各文件日志。11 号列迁移在新应用就位、旧配置写入方全部退出后单独执行。

**生产完整备份按本节单独恢复一次。** 工具的 `init` 专供空白演练库，只上传当前结构和种子。生产日常增量使用 `upgrade`。

### 2.4 窗口内启动空 Redis

```bash
REDIS_CLI=/usr/local/redis-7.4.9/bin/redis-cli
systemctl start redis-yigongbao.service
"$REDIS_CLI" -h 127.0.0.1 -p 6379 --askpass PING
"$REDIS_CLI" -h 127.0.0.1 -p 6379 --askpass INFO keyspace
"$REDIS_CLI" -h 127.0.0.1 -p 6379 --askpass INFO persistence
```

在 Java 启动前确认服务 active、认证返回 `PONG`、无历史业务键、`aof_enabled:1`，6379 仅监听回环。验证码、限流和签名 nonce 将从空状态重新积累。保留旧 Redis 容器及卷供窗口内回退。

## 3. 前后端服务打包发布与验证

### 3.1 在构建机打包并登记产物

从批准的干净发布版本构建，分别记录提交号、版本和 SHA256。后端仓库根目录用 JDK 21、Maven 执行：

```powershell
mvn -f yigongbao-parent/pom.xml -pl yigongbao-boot -am clean package
if ($LASTEXITCODE) { throw '后端构建或测试失败' }
$jars = @(Get-ChildItem ./yigongbao-parent/yigongbao-boot/target/yigongbao-boot-*.jar -File)
if ($jars.Count -ne 1) { throw '须确认唯一的可执行 JAR' }
Get-FileHash -Algorithm SHA256 -LiteralPath $jars[0].FullName
```

**发布单含前端时**，分别在 `医工宝前端PC`、`医工宝前端H5` 的独立发布副本中构建。两端请求同源 `/yi`。提前核对生产 WebSocket 地址，以及两端 `src/utils/signature.ts` 和最终 JS 中实际使用的签名值与生产 `APP_SIGN_SECRET` 一致，只记录比对结果。各仓库使用匹配锁文件的 Node/npm，以下代码在对应仓库各运行一次。

```powershell
$client = Read-Host '本构建副本是 pc 还是 h5'
if ($client -notin @('pc','h5')) { throw '前端类型无效' }
npm ci
if ($LASTEXITCODE) { throw '前端依赖安装失败' }
npm run build
if ($LASTEXITCODE -or !(Test-Path ./dist/index.html)) { throw '构建失败或缺少入口' }
tar -czf "$client-dist.tgz" -C dist .
if ($LASTEXITCODE) { throw '前端归档失败' }
Get-FileHash "./$client-dist.tgz" -Algorithm SHA256
```

### 3.2 预置后端和前端产物

1. 获预装授权后，通过固定主机密钥的 SSH 连接把 JAR、选发的静态包上传到本次独立暂存目录，逐个对比构建端 SHA256。将 JAR 安装为 `/home/app/yigongbao-native/yigongbao-native-java-8082/app.jar`。生产发布使用[原发布手册第 4、5 节的完整配置和 unit](RELEASE_RUNBOOK.md)；同目录的 `yigongbao-native.service` 文件为 `test,native` 演练模板，不能直接复制为生产服务。
2. `runtime.env` 为 `root:root 0600`。数据库连接使用 `127.0.0.1:3306/yigongbao`、`root` 及原数据库密码；Redis 使用回环 6379、原密码和原 DB 编号。沿用 `APP_SIGN_SECRET`、默认密码、邮件、COS、旧医工宝数据源等生效配置；`BACKUP_SHARED_HMAC_SECRET` 取备份子系统当前共享值（至少 32 字节）。在受限终端配置，使用 systemd EnvironmentFile 格式。
3. `config/application-native-prod.yml` 绑定 `127.0.0.1:8082`，COS 为默认平台，`yigongbao.backup.cos-deletion-enabled=false`。按 1.1 盘点保留仍有引用的存储平台、URL 和访问路径。生产 unit 设置 `prod,native-prod`、本后端的外部 `config/` 目录、`-Xms2g -Xmx4g -XX:MaxDirectMemorySize=512m`，并依赖 `mysqld.service`、`redis-yigongbao.service`。注册后仅载入 unit；启动留到 3.3。
4. 如发布前端，在 `/home/app` 同一文件系统下为每个选发端建本次独占的暂存目录，将校验后的包解压进去。检查 `index.html`、其引用资源、Nginx 工作用户的遍历/读取权限及适用的 SELinux 标签。保留未切换的现网目录供验收和回退。

### 3.3 发布后端，按发布单切换 PC/H5

1. 确认 2.3、2.4 均已通过，写入方仍受控。若 1.1 查到历史本地文件，停写后从旧应用容器的 `/app/files/.` 复制至新后端的 `files/`，设置应用运行用户权限，对比文件数量及抽样哈希，按原 URL 验证下载。
2. 检查后端 unit 后启动 Java，等待业务接口就绪。核对日志中启用的 Profile、数据库连接及 JVM 内存。下列最后一条须返回 `backend OK`。

```bash
systemd-analyze verify /etc/systemd/system/yigongbao-native.service
systemctl start yigongbao-native.service
systemctl status yigongbao-native.service --no-pager
journalctl -u yigongbao-native.service -n 100 --no-pager
curl -fsS --max-time 10 'http://127.0.0.1:8082/api/system/config/key?key=captcha.cooldown.seconds' |
  python3 -c 'import json,sys; assert json.load(sys.stdin)["code"]==200; print("backend OK")'
```

3. **默认沿用现网 PC/H5**，直接进入 3.4。若明确发布前端，在维护访问限制下逐端切换。主站以 UA 分流：PC 为 `/home/app/dist`，H5 为 `/home/app/h5`。确认当前站点为预期目录、暂存和旧版保存路径在同一文件系统，且旧版保存路径尚不存在。先把当前目录改名为本次唯一的旧版路径，再把已校验的对应暂存目录改名到原路径；第二次改名失败立即把旧版改回。记录每端的真实目录和切换结果。任一端失败时恢复本次已切的端，确保前后端版本配套。保留 Nginx 配置、TLS 和现有监听；8080 独立站点使用自己的目录，不能作为主站发布目标。

### 3.4 验收通过后开放写入

| 验收项 | 通过条件 |
|---|---|
| 数据与监听 | 2.3 对账及增量日志通过；Java 8082、MySQL 3306（以及启用的 33060）、Redis 6379 仅监听回环；三个旧容器均停止且禁用自动重启。 |
| PC/H5 及 API | 以桌面和移动 UA 访问 `https://view.yigongbao.com.cn/`，验证各自版本、静态资源、登录、订单分页及详情。反复请求 `/yi/system/config/key?key=captcha.cooldown.seconds` 得到业务码 200。用有权限账号访问 `/yi/order/statistics/overview`，按 traceId 核对签名请求成功。 |
| 文件与外部系统 | 验证 COS 历史文件、必要的本地/OSS 旧链接；经批准上传并清理测试文件；旧医工宝只读查询、备份子系统只读签名请求成功。 |
| 实时连接与代理 | 验证通知 WebSocket，仍在用的 8081 设备入口完成握手，回归 8080 站点。下载上游指向 IPv4；通用 API 与 WebSocket 使用 localhost。若 Nginx 同期出现 502 或连接 `[::1]:8082` 被拒，即便重试成功也暂停放量。 |
| 资源与任务 | 观察 `free -h`、`df -h`、Java `MemoryCurrent/MemoryPeak`、MySQL/Redis 与内核日志，无持续内存压力、OOM 或磁盘告警。记录待恢复的调度、设备及外部写入方，确认不会与旧栈重复执行。 |

验收负责人签字后启用原生服务开机自启，核实服务 active/enabled，保存配置版本、SQL 哈希、对账结果、前端旧版路径和回退保留期限。获准开放写入时再按记录恢复事件调度、设备和外部写入方，并解除维护。Nginx 在盘点时为 active、unit 为 disabled；记录其既有启动管理方式，本次切换无需重启主机或 Nginx。

```bash
systemctl enable mysqld.service redis-yigongbao.service yigongbao-native.service
systemctl is-enabled mysqld.service redis-yigongbao.service yigongbao-native.service
systemctl is-active mysqld.service redis-yigongbao.service yigongbao-native.service nginx.service
```

### 3.5 中止与回退

| 当前状态 | 负责人确认后的操作 |
|---|---|
| 仅停止旧 Java，旧数据服务仍健康 | 保持维护限制，执行 `docker start yigongbao-app`，恢复已变更的重启策略。从现网入口验证登录及订单读取，确认后恢复原写入方。 |
| 1.3 中途失败，例如只停了一项数据服务 | 逐个 inspect 容器状态与重启策略，对照 1.1 记录。先启动已停的旧数据服务，确认两项均健康；恢复实际改动过的策略，再启动旧 Java 并验收。 |
| 旧数据容器已停，新栈尚无须保留的写入 | 停新 Java，再停原生 Redis 和 MySQL；对已启用的原生 unit 关闭自启。核实相关端口释放。依次启动旧 MySQL、Redis，确认健康且旧库/键可读，再启动旧 Java。按原记录逐个恢复容器重启策略；若更换过前端，恢复对应旧目录。通过主站、签名接口和历史文件验收后再开放。 |
| 新栈已有正式写入，或无法确认 | 立即封住全部写入方，保全原生 MySQL、新增文件、相关 Redis 状态和日志。列清新订单、修改、外部回调等差异，由负责人决定回迁或补偿后再切流。直接使用封存的旧卷会遗漏切换后的写入。 |

判断回退分支时也要检查后台任务、数据库事件、设备及验收操作产生的数据。回到旧栈时，验证旧入口和数据后，在重新开放写入时按 1.1、1.2 的原值恢复旧 MySQL 事件调度和外部定时任务。旧卷、最终 SQL、原生数据和前端旧版均保留到回退窗口正式结束。
