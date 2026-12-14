# 医工宝 v1.0.2 生产原生部署实施记录

**实施窗口**　2026-11-28 至 2026-11-29，北京时间。\
**交付状态**　原 Docker 栈已停止，原生 MySQL、Redis、Java 已接管，PC/H5 已切换。生产 Nginx 转发的公开 API 已返回业务成功，设备推送有成功记录。登录态验收、全部设备重连和开机自启仍待收尾。

本记录按本次实际操作顺序编写。表中的行数、进程状态、连接次数均为对应核验时点的快照。下列启动、导入、重启等操作已执行，后续生产变更仍需逐项授权。

## 1. 生产主机与切换前基线

| 项目 | 本次现场记录 |
|---|---|
| 主机 | `81.70.104.108`，OpenCloudOS 9.4 x86_64，4 核、7.4 GiB 内存，无 Swap |
| SSH | 端口 `22`，运维账号 `root`。经实例绑定信息和实例本机 22 端口核对，运行中的 sshd 提供的 ED25519 指纹为 `SHA256:9oMnBaFH4VcUp9fRtglXzJLvQPjqv5rVOOPyAz1JzDg`。操作机专用信任文件为 `~/.ssh/known_hosts.yigongbao-prod`，连接使用严格主机密钥检查 |
| 原 Docker 部署 | `/home/app/yigongbao-java-prod-8082`。旧容器为 `yigongbao-app`、`yigongbao-mysql`、`yigongbao-redis`。旧 MySQL 为 8.0.46，使用宿主机端口 `3308` 转发至容器 `3306` |
| 对外入口 | Nginx 配置目录 `/etc/nginx`，生产主站 `view.yigongbao.com.cn`。80/443 服务 PC/H5，8081 接入设备 WebSocket，8080 为独立站点 |
| 迁移范围 | 按负责人决定，使用手动导出的 MySQL 全量 SQL 作为恢复点。Redis 原缓存免迁移，从独立空目录启动。历史生产文件使用 COS |

## 2. 停机前预装和发布准备

1. **安装 Java 和字体。** 导入获准的 EPOL 9 公钥，安装 `java-21-konajdk-headless`、`fontconfig`、`google-noto-sans-cjk-ttc-fonts`。Java 使用 KonaJDK 21.0.12，入口为 `/usr/bin/java`。对 `curl`、`python3`、`tar`、`gzip` 仅做可用性检查，构建留在本地。
2. **预装 Redis。** 查询主机仓库后，按批准的方案直接通过 DNF 安装 `7.2.15-4.oc9`。注册专用 unit `redis-yigongbao.service`，使用独立目录 `/var/lib/redis-yigongbao`。预装时专用服务未启动、自启关闭，发行版默认 Redis 和 Sentinel 服务已屏蔽。手册中的自备 7.4.9 包和对应二进制路径不适用于本机。
3. **预装 MySQL。** 安装 MySQL 8.4.13，配置经典协议和 X Protocol 仅绑定回环，目标端口分别为 `3306`、`33060`，使用独立原生数据目录。预装阶段 `mysqld.service` 保持屏蔽、未启动。旧容器继续使用原端口。
4. **准备后端目录。** 核对应用用户、父目录遍历权限后建立原生目录。工作目录为 `/home/app/yigongbao-native/yigongbao-native-java-8082`。专用用户及组为 `yigongbao-native`，后端目录和 `config/` 由 root 管理，按 `root:yigongbao-native 0750` 授权，`logs/` 和 `files/` 供应用用户写入。生产配置和程序路径见第 3 节。
5. **构建并上传后端。** 调整原容器内的本地文件目录，提交为 `8eee8c08`，从该提交的独立发布副本构建。使用 JDK 21、Maven 打包 `yigongbao-boot` 及所需模块。此前测试运行有 41 项失败、11 项错误，经负责人明确批准，本次打包使用 `-DskipTests`。将 JAR 上传并部署为工作目录下的 `app.jar`。
6. **配置并注册 Java。** 写入 `runtime.env`、`config/application-native-prod.yml` 并静态核对。注册 `/etc/systemd/system/yigongbao-native.service` 后执行 `systemctl daemon-reload`。此时旧后端仍占用 8082，原生 Java 保持未启动、自启关闭。后端启停由 systemd 管理。
7. **发布 PC 和 H5。** 在两个前端仓库的独立发布副本中安装依赖并构建，分别归档、上传至生产暂存目录。核对 Nginx 实际站点路径后，另获授权备份原前端并切换新产物。PC 继续使用 `/home/app/dist`，H5 继续使用 `/home/app/h5`。本次顺序为先切前端，再停旧容器。

### 构建产物留存

下表为编制本记录时重新计算的**本地发布副本** SHA256。后端 JAR 文件名中的 Maven 版本为 `1.0.0`，本次应用对外版本由 `APP_VERSION=v1.0.2` 指定。

| 产物 | 源码提交 | 本地交付文件 | SHA256 |
|---|---|---|---|
| 后端 | `8eee8c08` | `yigongbao-boot-1.0.0.jar` | `53A62B72D14039A608E1157A014B5EC8488BE665DA532D5D84AF2AF1AE17ECEA` |
| PC | `d10ad186` | `pc-d10ad186-dist.tgz` | `2D642D9798B71A38E5171D007DD637E3EFE11F4196C13A17EAB6555906B8F57A` |
| H5 | `67054433` | `h5-67054433-dist.tgz` | `C6671DBA48DF371963A59D97A83DFAA8154F430AE34663BECDB196B2C793B566` |

本地发布副本位于 `D:\01_Project\02_Personal\.codex-worktrees` 下。后端目录为 `ygb-release-8eee8c08`，前端构建日志和压缩包位于 `ygb-frontend-1795881995141`。

## 3. 原生后端实际运行配置

以下相对路径均以 `/home/app/yigongbao-native/yigongbao-native-java-8082` 为基准。

| 配置位置或用途 | 本次配置 |
|---|---|
| systemd | `yigongbao-native.service` 依赖 `mysqld.service`、`redis-yigongbao.service`，在两者之后启动。异常退出策略为 `Restart=on-failure` |
| Java 和 Spring | `/usr/bin/java`，堆参数 `-Xms2g -Xmx4g`，直接内存 `-XX:MaxDirectMemorySize=512m`。启用 `prod,native-prod`，外部配置位于 `config/`。启动日志已确认两个 Profile 生效 |
| HTTP | `config/application-native-prod.yml` 绑定 `127.0.0.1:8082`，生产上下文为 `/api` |
| 环境变量 | systemd 通过 `EnvironmentFile` 加载 `runtime.env`，属主及权限 `root:root 0600`。最终包含 `APP_VERSION=v1.0.2` |
| 主数据库 | `DB_HOST=127.0.0.1`、`DB_PORT=3306`、`DB_NAME=yigongbao`、`DB_USERNAME=root`。`DB_PASSWORD` 沿用生产数据库原值。切换时 `event_scheduler=OFF` |
| Redis | `REDIS_HOST=127.0.0.1`、`REDIS_PORT=6379`，`REDIS_PASSWORD` 沿用生产原值。实例启用密码认证和 AOF，首次启动时空库 |
| 存储 | `tencent-cos-1` 为默认平台，历史文件沿用 COS。原生覆盖配置关闭 OSS 和本地存储平台，`yigongbao.backup.cos-deletion-enabled=false` |
| 签名与外部依赖 | `APP_SIGN_SECRET` 沿用生产值。`BACKUP_SHARED_HMAC_SECRET` 使用负责人指定的本地备份子系统生效值。COS 凭据、邮件、默认密码及旧系统数据源参数保存在受限的生产配置中 |

## 4. 停旧容器、恢复 MySQL 和执行数据变更

1. 负责人手动导出 `update_deploy_sql/00_backup-20261129.sql`，并明确确认该文件可作为恢复点。文件为 **208,022,023 字节**，本地 SHA256 为 `30F83F6E9EE485A878AC8681CDC4CE21F7670557931D5058947953A7947CCBCB`。该文件由负责人在通知停止旧容器时提供，导出结束至旧服务停止之间的写入情况未单独对账。
2. 按批准范围停止旧 Java、MySQL 和 Redis 容器。三个容器状态均为 `exited`，保留原容器和数据卷供回退使用。
3. 解除 `mysqld.service` 屏蔽，启动并初始化原生 MySQL。设置生产数据库原密码并验证登录。首次启动阶段与建业务库、导入 SQL 分步进行。
4. 向原生 `yigongbao` 库恢复确认的 `00`。在执行增量前，逐表核对 69 张表的表名和行数，合计 **527,809 行**。
5. 逐份执行下表 01 至 08。全部成功后，按单独授权执行最后一项历史修复。以下为已完成的生产执行清单。尤其是 02 含无条件加列，当前目录的修复脚本设置为 `@apply = 1`，重跑会进入写入流程。

| 顺序 | `update_deploy_sql/` 下的实际文件 | 变更用途 |
|---|---|---|
| 01 | `01_2026-10-27-backup-production-migration.sql` | 备份子系统表、权限与迁移数据 |
| 02 | `02_migration-20261117-add-design-model-remark.sql` | 设计模型备注字段 |
| 03 | `03_2026-11-24-backup-cleanup-icon.sql` | 备份清理菜单图标 |
| 04 | `04_2026-11-24-order-statistics.sql` | 订单统计菜单与角色授权 |
| 05 | `05_2026-11-25-processing-application.sql` | 加工申请、文件版本和生产件关联 |
| 06 | `06_2026-11-26-processing-document-confirmation.sql` | 加工文件版本确认 |
| 07 | `07_2026-11-27-order-provide-udi.sql` | 草稿和正式订单的 UDI 提供标记 |
| 08 | `08_2026-11-27-order-work-hours-dict.sql` | 订单工作时段字典 |
| 修复 | `repair-production-missing-models.sql` | 补录历史多模型生产件，更新受影响的生产记录 |

**迁移后快照**　93 张基础表，`order_main` 4,075 行，`production_record` 3,352 行，`production_product` 6,839 行。历史修复涉及 456 条生产记录，补录 668 个生产件。438 张历史流转卡仍待通过应用重新生成。69,602 条 COS 引用标记为 `NEEDS_REVIEW`，COS 删除保持关闭。

## 5. 顺序启动 Redis、后端，验证生产入口

| 顺序 | 实施操作 | 当时的核验结果 |
|---|---|---|
| 1 | 确认 MySQL 已运行，执行 `systemctl start redis-yigongbao.service` | `active`，仅监听 `127.0.0.1:6379`。匿名 `PING` 返回 `NOAUTH`，使用后端配置的密码返回 `PONG`。`INFO keyspace` 无业务键，`DBSIZE=0`，`aof_enabled:1` |
| 2 | 执行 `systemctl start yigongbao-native.service`，核对监听与启动日志 | 2026-11-29 00:29:02 首次启动完成，耗时 11.939 秒。服务为 `active/running`，监听本机 8082，核验时自动重启次数为 0 |
| 3 | 本机直连 `/api/system/config/key?key=captcha.cooldown.seconds`，再经生产域名源站 HTTPS 请求 `/yi/system/config/key?key=captcha.cooldown.seconds` | 两次均返回 HTTP 200、业务码 200 |
| 4 | 只读核对 `/etc/nginx/nginx.conf`、8081 监听及当前 Java 进程的设备日志 | Nginx 在 `0.0.0.0:8081` 监听。版本号补配重启前，该 Java 进程已有 1 条设备连接建立、1 条加工中心推送处理成功记录 |

**设备 WebSocket 的线上路径**\
`ws://81.70.104.108:8081/` → Nginx 的 `location /` → `http://localhost:8082/api/ws/device` → Spring 设备处理器 `/ws/device`。Nginx 使用 `proxy_http_version 1.1`，传递 `Upgrade $http_upgrade` 和 `Connection "upgrade"`。后端上下文 `/api` 是上游 URI 的一部分。主站 API 则将 `/yi/` 转发到 `http://localhost:8082/api/`。

## 6. 补配 APP_VERSION 并重启验证

1. 只读核对确认 `runtime.env` 和当时运行的 Java 进程均缺少 `APP_VERSION`。发布代码中的 `AuthController` 使用 `${APP_VERSION:}` 读取部署版本，并通过 `/system/auth/version` 返回。
2. 按负责人指定值向 `runtime.env` 写入 `APP_VERSION=v1.0.2`，保留 `root:root 0600`。此次仅调整环境文件，systemd 在下次启动服务时重新读取。
3. 执行 `systemctl restart yigongbao-native.service`。重启后 PID 为 `3052512`，状态为 `active/running`。已在该进程环境中核实 `APP_VERSION=v1.0.2`。MySQL、Redis、Nginx 均未因本次补配而重启。
4. 再次通过生产 Nginx 验证公开配置接口，HTTP 200、业务码 200。匿名直连后端和访问公网 `/yi/system/auth/version` 均得到 HTTP 200、**业务码 401**，与登录拦截配置一致。登录后返回的 `data` 仍待核对为 `v1.0.2`。

## 7. 交接、只读复核与回退依据

| 待办事项 | 验收或处理条件 |
|---|---|
| 业务验收 | PC、H5 登录，检查静态资源、订单列表和详情、签名统计接口、历史 COS 文件下载，以及登录态版本接口。验证通知 WebSocket、备份子系统签名请求、旧系统只读查询及 8080 独立站点 |
| 设备与运行观察 | 设备成功上报记录早于最后一次 Java 重启。按加工中心核对重连及新上报，观察 Nginx 502、连向 `[::1]:8082` 被拒、内存峰值、磁盘余量和 OOM 日志 |
| 服务与任务 | 最近核验时 `mysqld.service`、`redis-yigongbao.service`、`yigongbao-native.service` 均为运行中、自启关闭。负责人确认验收后另行批准自启，并确认事件调度、外部写入方的恢复安排 |
| 数据善后 | 跟进 438 张流转卡重新生成及 COS 引用复核。数据处理和开启 COS 删除均需另行确认 |
| 回退与留档 | 保留原 Docker 容器和卷、确认的 `00`、PC/H5 旧版备份。前端旧版备份的绝对路径和回退保留截止时间尚待补录。原生服务已成功处理设备上报，回退前须核对新库写入与文件差异，避免使用旧卷丢失切换后的数据 |

以下命令供取得只读核查授权后复查，结果应按实际复查时间另行留存。

```bash
systemctl is-active mysqld.service redis-yigongbao.service yigongbao-native.service
systemctl is-enabled mysqld.service redis-yigongbao.service yigongbao-native.service
ss -lntp | grep -E ':(3306|33060|6379|8081|8082) '
stat -c '%a %U:%G %n' /home/app/yigongbao-native/yigongbao-native-java-8082/runtime.env
grep '^APP_VERSION=' /home/app/yigongbao-native/yigongbao-native-java-8082/runtime.env
curl -fsS --resolve view.yigongbao.com.cn:443:127.0.0.1 \
  'https://view.yigongbao.com.cn/yi/system/config/key?key=captcha.cooldown.seconds'
```

相关依据见[生产切换手册](PRODUCTION_CUTOVER.md)、[生产发布手册](RELEASE_RUNBOOK.md)及[增量 SQL 清单](../../update_deploy_sql/README.md)。查阅旧手册时，以本记录中的 Redis 实装版本、设备代理路径和 `APP_VERSION` 用途为准。
