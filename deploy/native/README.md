# 医工宝原生部署 · 基础环境

## 已有生产服务器

现有生产服务器的 **Java 后端、MySQL、Redis 都在 Docker 中运行，只有 Nginx 和 PC/H5 前端已在宿主机运行**。本次将这三个容器服务全部迁为系统服务，迁移现有 MySQL 数据与 Redis 数据，保留现有 Nginx、前端和 COS。**正式生产部署直接沿用现网前端 Nginx 配置，无需重新配置或重载 Nginx。** 后文创建 PC/H5 站点和配置反向代理的步骤仅适用于空白演练机。完成基础准备后进入 [生产发布手册](RELEASE_RUNBOOK.md)。只读核查确认生产主机 `81.70.104.108` 为 OpenCloudOS 9.4 x86_64、4 核、约 7.4 GiB RAM、无 Swap、根盘约 54 GiB 可用。旧 MySQL 数据卷约 15 GiB，旧应用文件卷约 1 GiB。切换前预留旧卷、原生数据、备份、导入临时空间及日志并存的容量。

### 切换前只读核查

生产发现与正式部署是两次独立操作。只授权查看时，只执行本节的检查，不执行后面的安装、归档、上传、配置写入、SQL 导出或服务管理。也不运行 Redis `--rdb`、`SAVE`、`BGSAVE`、`CONFIG SET`，不触发实际登录、文件上传等业务请求。SSH 和操作系统可能记录正常的访问审计日志。

以下命令只查看主机、服务、端口、容器元数据及已知目录；如权限不足，记为未核实，不修改授权。容器名以 `docker ps` 的结果为准：

```bash
hostname -f
cat /etc/os-release
free -h
df -h / /home
ss -lnt
systemctl show nginx -p ActiveState -p FragmentPath -p ExecStart
sudo docker ps -a --format 'table {{.Names}}\t{{.Image}}\t{{.Ports}}\t{{.Status}}'
sudo docker inspect --format '{{.Name}} {{.HostConfig.RestartPolicy.Name}} {{range .Mounts}}{{.Type}}:{{.Source}} -> {{.Destination}}; {{end}}' \
  yigongbao-app yigongbao-mysql yigongbao-redis
ls -ld /home/app /home/app/dist /home/app/h5 /home/app/yigongbao-native /etc/nginx
sudo find /etc/nginx -maxdepth 2 -type f -name '*.conf' -print
```

查看 Nginx 时按已确认的主配置和 include 路径只读打开文件，核对 `listen`、`server_name`、前端根目录、API upstream、下载和 WebSocket 路由。只读阶段不要运行 `nginx -t/-T`、重载或重启服务。仅查看必要字段；不要完整输出 Docker 环境变量、进程环境、`.env`、证书私钥或数据库口令。核查结束后先报告已确认事实和待确认项，等待单独的生产变更授权。

### 获得部署授权后准备原生环境

1. 先从部署负责人取得实际生产 SSH 地址、发布版本和切换窗口。不要把演练 IP 或演练库名当生产值。在本机终端登录 `ssh 用户@已确认的生产主机`；后续标记“服务器”的命令都在 SSH 终端运行。
2. 登录后核对系统版本、三个容器及端口。先安装原生组件，**暂不停止旧容器或启动原生数据服务**。特别是旧 Redis 已占用宿主机 `6379`，原生 Redis 必须等端口释放。已有 Nginx 不重装、不停站。

```bash
hostname -f
cat /etc/os-release
id
java -version
curl --version
python3 --version
command -v mysql || true
command -v mysqldump || true
sudo ss -lntp
sudo docker ps --format 'table {{.Names}}\t{{.Ports}}\t{{.Status}}'
```

Java 使用 21。MySQL 优先选与源库 **8.0.46** 兼容、经过审批的原生包；若 OpenCloudOS 9.4 软件源提供的是 **8.4**，先在隔离的同版本实例验证逻辑备份恢复、字符集、SQL 模式、`DEFINER` 和 Java 登录，再在生产选定包版本。下面的查询和安装只在有部署授权后执行。软件包选择、版本和测试结果须记入发布记录。

```bash
sudo dnf --showduplicates list mysql-server java-21-konajdk-headless
sudo systemctl mask mysqld.service
# 在核定版本后执行，把 MYSQL_RPM 值设成 dnf 确认的完整 NEVRA。
read -r -p '已核准的 MySQL Server RPM 完整版本标识: ' MYSQL_RPM
if [[ "$MYSQL_RPM" == mysql-server-8.* ]]; then
  sudo dnf install -y "$MYSQL_RPM" java-21-konajdk-headless \
    google-noto-sans-cjk-ttc-fonts fontconfig curl python3 tar gzip
else
  echo '未指定已核准的 MySQL 8 RPM，停止安装' >&2
fi
java -version
mysqld --version
systemctl is-enabled mysqld.service
```

最后一行预期显示 `masked`。不要用演练机的 MySQL 安装结果推断生产仓库版本。已有 Nginx 不重装。生产 Redis 走下文的 7.4.9 固定安装方式，**不要安装默认 Redis RPM 作为替代**。

3. 建立应用用户和后端目录。已有的 `/home/app` 保留原权限。现有生产前端仍在原目录，不需要创建新的前端目录。

```bash
id yigongbao-native >/dev/null 2>&1 || sudo useradd --system --user-group \
  --home-dir /home/app/yigongbao-native --shell /usr/sbin/nologin yigongbao-native
if [ ! -d /home/app ]; then
  sudo install -d -o root -g root -m 0755 /home/app
fi
BASE=/home/app/yigongbao-native
BACKEND="$BASE/yigongbao-native-java-8082"
sudo install -d -o root -g root -m 0755 "$BASE"
sudo install -d -o root -g yigongbao-native -m 0750 "$BACKEND" "$BACKEND/config"
sudo install -d -o yigongbao-native -g yigongbao-native -m 0750 "$BACKEND/logs" "$BACKEND/files"
sudo -u yigongbao-native test -w "$BACKEND/logs" &&
sudo -u yigongbao-native test -w "$BACKEND/files" &&
echo '应用目录权限检查通过'
```

看不到通过提示时，先用 `namei -l /home/app/yigongbao-native/yigongbao-native-java-8082/logs` 检查父目录遍历权限。在不改变现网目录归属的前提下修复后继续。正式生产的 Java 只监听回环 `8082`，已有 Nginx 保持现网入口。无需增加公网的 Java、MySQL 或 Redis 端口。

4. 预先写原生数据库配置。在生产 OpenCloudOS 使用 `sudoedit /etc/my.cnf.d/99-yigongbao.cnf`。在旧库核对版本、排序规则和 `sql_mode`；下面的字符集与排序规则来自当前生产 Compose，其他参数按旧库实测核定。

```ini
[mysqld]
port=3306
bind-address=127.0.0.1
mysqlx-bind-address=127.0.0.1
character-set-server=utf8mb4
collation-server=utf8mb4_unicode_ci
sql-mode=STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION
```

原生 MySQL 只允许回环。继续使用旧业务库名 `yigongbao` 和 `root` 用户名，原生实例的本地 root 和应用 `runtime.env` 必须使用现网生产应用实际生效的原密码。旧容器凭据用于源库导出和回退。不要复制旧容器的系统库或认证参数 `default-authentication-plugin`；MySQL 8.4 中该参数已移除。原凭据核对和登录验收见生产发布手册。

### 安装固定版本 Redis 7.4.9

源 Redis 7.4.9 的快照头为 `REDIS0012`。7.2 不可直接恢复该快照。此方案先在隔离的 **OpenCloudOS 9.4 x86_64** 构建机准备 Redis 7.4.9 运行包，同版本验证恢复，再交给生产使用。不要在生产主机编译。源码校验和来自 [Redis 发布校验和列表](https://github.com/redis/redis-hashes)。构建机上的命令：

```bash
(
set -euo pipefail
sudo dnf install -y gcc make tcl curl tar gzip
work=$(mktemp -d)
cd "$work"
curl -fL -o redis-7.4.9.tar.gz https://download.redis.io/releases/redis-7.4.9.tar.gz
printf '%s\n' 'a71a67b47b2705d3448f0400573e3ad5c4c9f8c18236f426dc6acc7284bf42ad  redis-7.4.9.tar.gz' | sha256sum -c -
tar -xzf redis-7.4.9.tar.gz
make -C redis-7.4.9 -j2
make -C redis-7.4.9 test
mkdir bundle
install -m 0755 redis-7.4.9/src/redis-{server,cli,check-rdb,check-aof} bundle/
./bundle/redis-server --version
tar -czf redis-7.4.9-opencloudos-x86_64.tgz -C bundle .
sha256sum redis-7.4.9-opencloudos-x86_64.tgz
printf '产物位于 %s\n' "$work"
)
```

在隔离机验证这份产物可以启动、读取 `REDIS0012` 快照、生成多文件 AOF 并重启后保留数据。将产物及独立记录的 SHA256 通过批准的渠道交给生产部署人。正式获准后把压缩包放到生产 SSH 用户家目录，执行：

```bash
(
set -euo pipefail
archive="$HOME/redis-7.4.9-opencloudos-x86_64.tgz"
read -r -p '构建记录中的 Redis 运行包 SHA256: ' expected
[[ "$expected" =~ ^[A-Fa-f0-9]{64}$ ]]
printf '%s  %s\n' "${expected,,}" "$archive" | sha256sum -c -
if ! id yigongbao-redis >/dev/null 2>&1; then
  sudo useradd --system --user-group --home-dir /var/lib/redis-yigongbao --shell /usr/sbin/nologin yigongbao-redis
fi
stage=$(mktemp -d)
tar -xzf "$archive" -C "$stage"
"$stage/redis-server" --version | grep -F 'v=7.4.9'
sudo install -d -o root -g root -m 0755 /usr/local/redis-7.4.9/bin
sudo install -o root -g root -m 0755 "$stage"/redis-{server,cli,check-rdb,check-aof} /usr/local/redis-7.4.9/bin/
sudo install -d -o root -g yigongbao-redis -m 0750 /etc/redis-yigongbao
sudo install -d -o yigongbao-redis -g yigongbao-redis -m 0750 /var/lib/redis-yigongbao
)
```

用 `sudoedit /etc/redis-yigongbao/redis.conf` 写入下方配置，替换密码占位。密码与原生产 Redis 一致，按 Redis 配置的引号及转义规则写，不用 SSH 密码。若源端的数据库数量、内存淘汰及持久化设置与默认不同，按源实测补齐。首次恢复用 `appendonly no` 加载新 RDB，后续在发布手册中恢复 `appendonly yes`。

```conf
bind 127.0.0.1
protected-mode yes
port 6379
daemonize no
logfile ""
dir /var/lib/redis-yigongbao
dbfilename dump.rdb
appendonly no
requirepass "<生产 Redis 原密码>"
```

```bash
sudo chown root:yigongbao-redis /etc/redis-yigongbao/redis.conf
sudo chmod 0640 /etc/redis-yigongbao/redis.conf
sudo tee /etc/systemd/system/redis-yigongbao.service >/dev/null <<'UNIT'
[Unit]
Description=Yigongbao Redis 7.4.9
After=network.target

[Service]
Type=simple
User=yigongbao-redis
Group=yigongbao-redis
ExecStart=/usr/local/redis-7.4.9/bin/redis-server /etc/redis-yigongbao/redis.conf
Restart=on-failure
RestartSec=5
NoNewPrivileges=true
ProtectSystem=strict
ReadWritePaths=/var/lib/redis-yigongbao
UMask=0027

[Install]
WantedBy=multi-user.target
UNIT
sudo systemd-analyze verify /etc/systemd/system/redis-yigongbao.service
sudo systemctl daemon-reload
```

此处不要启动或启用 `redis-yigongbao.service`。旧 Docker Redis 继续占用 6379，等正式停写、快照导出完成并停止容器后再启动原生 Redis。

## 从零搭建隔离演练机

完整系统从零演练按本节安装基础服务，然后按[演练发布手册](REHEARSAL_RUNBOOK.md)上传 JAR、从仓库 `update_deploy_sql` 初始化空库、启动 Java，最后部署 [PC、H5 和 Nginx](FRONTEND_REHEARSAL.md) 并从浏览器验收。构建机须具备 JDK 21、Maven、两端项目要求的 Node/npm、tar 和 OpenSSH 客户端。测试机须能同时容纳完整快照、恢复后的数据和日志，并为 4 GiB Java 堆、堆外内存、MySQL 和 Redis 留出内存。

本节仅用于空白演练机。Ubuntu 24.04 使用下面命令；OpenCloudOS 9.6 使用文末的安装和服务名差异。应用配置、数据库恢复及验收见 [隔离演练手册](REHEARSAL_RUNBOOK.md)。

以下命令在 Ubuntu 上以有 sudo 权限的部署用户执行。项目统一使用 `/home/app/yigongbao-native`，Nginx、MySQL、Redis 继续使用 Ubuntu 的系统服务及默认配置目录。

## 1. 安装依赖

```bash
sudo apt-get update
sudo apt-get install -y openjdk-21-jre-headless nginx mysql-server redis-server \
  fontconfig fonts-noto-cjk curl openssl
java -version
mysql --version
redis-server --version
nginx -v
```

服务器只需 Java 21 JRE，Maven 和 Node.js 装在构建机。字体包供图形验证码、文档和图片渲染使用。

## 2. 建立应用用户与目录

```bash
id yigongbao-native >/dev/null 2>&1 || sudo useradd --system --user-group \
  --home-dir /home/app/yigongbao-native --shell /usr/sbin/nologin yigongbao-native

BASE=/home/app/yigongbao-native
BACKEND="$BASE/yigongbao-native-java-8082"
if [ ! -d /home/app ]; then
  sudo install -d -o root -g root -m 0755 /home/app
fi
sudo install -d -o root -g root -m 0755 "$BASE"
sudo install -d -o root -g yigongbao-native -m 0750 "$BACKEND" "$BACKEND/config"
sudo install -d -o yigongbao-native -g yigongbao-native -m 0750 "$BACKEND/logs" "$BACKEND/files"
sudo -u yigongbao-native test -w "$BACKEND/logs"
sudo -u yigongbao-native test -w "$BACKEND/files"
```

目录分工如下。JAR、配置和静态产物由部署者通过 sudo 发布，Java 运行用户只写日志和本地文件。

```text
/home/app/yigongbao-native/
├── yigongbao-native-java-8082/
│   ├── app.jar
│   ├── runtime.env
│   ├── config/  （按场景放置演练或正式生产覆盖文件）
│   ├── logs/
│   └── files/
└── yigongbao-native-frontend/  （仅空白主机需要新建前端时创建）
    ├── pc/
    └── h5/
```

## 3. 确认基础服务和监听范围

```bash
sudo systemctl enable --now mysql redis-server
sudo mysql -Nse 'SELECT VERSION(), @@bind_address, @@mysqlx_bind_address;'
redis-cli -h 127.0.0.1 ping
sudo ss -lntp
```

MySQL 的 `3306` 和 `33060`、Redis 的 `6379` 应仅监听回环地址。Ubuntu 新安装通常已经如此，以上检查为准。如发现公网监听，先调整 MySQL 的 `/etc/mysql/mysql.conf.d/mysqld.cnf`（`bind-address` 和 `mysqlx-bind-address`）或 Redis 的 `/etc/redis/redis.conf`（`bind` 和 `protected-mode`），重启对应服务复查。演练不开放数据库远程端口。

已有生产站点沿用现有 Nginx 配置和前端目录，跳过下方停用命令。APT 可能自动启动 Nginx。全新且无其他站点的主机上，停用发行版的默认站点，等待发布手册配置演练站点：

```bash
if [ "$(readlink /etc/nginx/sites-enabled/default 2>/dev/null || true)" = /etc/nginx/sites-available/default ]; then
  sudo unlink /etc/nginx/sites-enabled/default
fi
sudo systemctl disable --now nginx
```

新增演练主机默认 Java `127.0.0.1:8082`、PC `127.0.0.1:8080`、H5 `127.0.0.1:8083`。默认通过 SSH 隧道访问。现有演示机的 PC HTTP 8080 是单独开放的测试入口，生产部署不套用。到此转入 [隔离演练手册](REHEARSAL_RUNBOOK.md)。

## OpenCloudOS 9.6 演练差异

2026-11-19 的重装演练机实际使用 OpenCloudOS 9.6。先读 `/etc/os-release`，确认发行版再选命令。此系统用原生 RPM 包替换 Ubuntu 安装步骤，应用目录、JAR 和 Profile 保持一致。

```bash
sudo dnf install -y mysql-server redis nginx java-21-konajdk-headless \
  google-noto-sans-cjk-ttc-fonts fontconfig openssl tar gzip
printf '[mysqld]\nbind-address=127.0.0.1\nmysqlx-bind-address=127.0.0.1\n' \
  | sudo tee /etc/my.cnf.d/99-yigongbao-loopback.cnf >/dev/null
sudo systemctl enable --now mysqld redis
sudo mysql -Nse 'SELECT VERSION(), @@bind_address, @@mysqlx_bind_address;'
redis-cli ping
```

- 历史空白机演练使用 `mysqld.service` 和 `redis.service`，版本为 KonaJDK 21.0.12、MySQL 8.4.13、Redis 7.2.15、Nginx 1.29.8。**这不是生产 Redis 恢复基线**：需要验证生产 Redis 快照的新演练，按上方固定版本流程也使用 Redis 7.4.9 和 `redis-yigongbao.service`。
- 若需要空白演练机的前端，Nginx 工作用户使用 `nginx`，建立 `/etc/nginx/snippets/`，站点文件写到 `/etc/nginx/conf.d/yigongbao-native.conf`，跳过 Ubuntu 的站点软链接。新装包的默认 80 端口 server 块直接位于 `/etc/nginx/nginx.conf`，仅在确认没有现有站点时备份配置并移除该默认块，执行 `sudo nginx -t` 后再启动。
- 上传和 SSH 隧道命令中的用户名使用本次授权的登录账号。执行手册前确认本机 SSH 转发正常。

