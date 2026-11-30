# 医工宝生产 MySQL 每日备份与 Windows 双副本恢复手册

**适用范围**　生产库 `yigongbao`，原生 MySQL 8.4.13。每天北京时间 **03:10** 在线导出，使用固定口令生成加密归档，生产服务器和腾讯云 COS 各留一份。当天两端校验均成功后，才清理过期备份。本文时间均为北京时间。

**首次验收**　2026-11-30 首备成功。从服务器目录和 COS 分别下载的两份归档，已在 Windows 本机 MySQL 8.0.45 的两个独立库实际恢复。每库 **93 张表、607,569 行**，逐表行数及两库之间的数据校验和全部一致。首备指纹和演练证据见第 5、6 节。

## 1. 部署位置与运行身份

| 项目 | 本次部署值 |
|---|---|
| 生产源库 | 主机 `81.70.104.108`，通过本机 socket `/var/lib/mysql/mysql.sock` 连接 `yigongbao`。部署时 93 张基础表均为 InnoDB，GTID 为 OFF |
| 程序 | `/opt/yigongbao-mysql-backup/backup.py`；同目录 `setup.py` 用于首次初始化。独立 Python 环境在 `venv/`，实装依赖清单为 `requirements-installed.txt`。本次使用 py7zr 1.1.4 和 COS Python SDK 1.9.46 |
| 调度 | `/etc/systemd/system/yigongbao-mysql-backup.service` 为 oneshot；同目录 `yigongbao-mysql-backup.timer` 使用 `OnCalendar=*-*-* 03:10:00 Asia/Shanghai`、`Persistent=true`、`AccuracySec=1s` |
| 操作系统与数据库账号 | Linux 任务用户及组为 `ygb-mysql-backup`。MySQL 账号为 `'ygb_mysql_backup'@'localhost'`，在业务库有 `SELECT, SHOW VIEW, TRIGGER, EVENT`，另有全局 `SHOW_ROUTINE` |
| 凭据 | root 专用目录 `/etc/yigongbao-mysql-backup/`，`mysql.cnf`、`cos.json`、`archive.pass` 权限为 `0600`，分别用于数据库登录、COS 签名和归档解密。systemd 通过 `LoadCredential` 提供给任务 |
| 备份根目录 | `/var/backups/yigongbao/mysql/`，任务用户所有，目录权限 `0700`，任务 `UMask=0077` |
| COS | 北京地域 `ap-beijing`，桶 `joye3d-1407493442`，专用前缀 `db-backup/mysql/yigongbao/`。对象键为前缀加归档文件名 |

备份根目录中，`dumps/` 存加密归档，`manifests/YYYY-MM-DD.json` 存每日状态，`logs/backup-YYYY-MM-DD.jsonl` 存阶段日志，`work/` 是受限临时 SQL 和解密校验目录。`task.lock` 配合 `flock -n` 防止两个任务同时运行。

**访问边界。** 部署前核实桶 ACL 向 `AllUsers` 授予了 READ、WRITE，版本控制未启用，无桶级生命周期规则。备份上传在创建对象时指定 `ACL=private`。任务检查对象 ACL 仅授权所有者，并验证匿名读取返回 403。固定口令已被证实出现在公开前端资源中，归档保密依赖私有对象权限和本地文件权限。口令明文、COS 密钥、签名下载地址均不应写入发布记录。生产业务文件使用原有桶配置。

## 2. 首次部署和每日执行顺序

1. **准备环境。** 核对 `/usr/bin/mysqldump`、MySQL 服务端版本、表引擎和根盘余量。本次程序及依赖装在独立目录，创建专用账号、凭据和备份目录后注册 service、timer。任务以较低 CPU 和 I/O 优先级运行，`CPUQuota=100%`，执行上限 4 小时。安排导出时避开业务表 DDL。
2. **验证新对象的访问权限。** 首次运行先在备份前缀的 `.checks/` 下创建无业务数据的小对象。验证签名可读、对象仅所有者有权、匿名读取 403，再删除测试对象。预检通过后才导出真实数据。后续每个正式归档仍单独核验私有权限。
3. **在线导出。** 使用专用 MySQL 凭据，通过 socket 执行 `mysqldump`。参数包含 `--single-transaction --quick --no-tablespaces --set-gtid-purged=OFF --routines --events --triggers --hex-blob --default-character-set=utf8mb4`。检查退出码、SQL 大小和建表数，并计算原始 SQL 的 SHA256。
4. **加密并验证本地包。** 以固定口令生成 AES-256 加密且隐藏内部文件名的 `.7z`。完整解密后重新计算 SQL 的 SHA256，与原始导出一致才将归档移动到 `dumps/`。日清单记录归档字节数和 SHA256。正式文件名格式为 `yigongbao-YYYY-MM-DD-<32位随机标识>.7z`。
5. **上传并验证 COS。** 上传临时中断时，同日重跑可复用已登记且哈希一致的本地包。若对象键已存在，先校验现有对象。验收包括本地与远端长度、CRC64、对象 ACL、匿名拒绝，以及签名下载全包后的 SHA256。完成后才记录 `cloud_verified`。
6. **执行留存策略。** 只有本轮完成两端验证、且仍为同一北京时间日期，才进入清理。成功后清单记为 `state=success`。首次上线先手动运行服务、检查清单，再启用 timer。首次启用时实测下一次计划为 **2026-12-01 03:10:00**；日常以当前 timer 输出为准。

## 3. 双端清理与故障处理

按**备份日期**保留今天、昨天和前天。例如 12 月 3 日两端校验成功后，清理 11 月 30 日及更早的任务归档。若 12 月 3 日上传失败，则当天两端均跳过清理，旧文件可能暂时超过三天。同日补传成功后再按该日窗口清理。

| 现场情况 | 查看什么，如何处理 |
|---|---|
| 导出或解密失败 | 查看清单的 `failure.stage`、`failure.reason` 和对应 journal。检查 MySQL socket、备份账号权限及磁盘余量。保留已有正式备份 |
| 本地成功，上传或云端验证失败 | 核对本地 `sha256`、COS 对象键、可用凭据及私有读取结果。同日获准重试时重新运行同一 service，复用匹配的本地归档。对象校验不一致时先查原因 |
| 清理中途失败 | 单项按旧清单定位，先核对并清理 COS，再核对并清理本地文件。每端分别登记 `cloud_removed`、`local_removed`；下一次双端校验成功后继续未完成项。已经完成的单项删除无法撤销 |
| 需要追查旧任务 | 日志及已完成双端清理的清单在成功清理阶段按约 30 天滚动。未完成清理的旧清单保留供重试。手动切换恢复点 `00_backup-20261129.sql` 不属于任务归档 |

清理只认每日清单、指定桶和前缀、符合日期与标识规则的文件名。远端删除前核对长度和 CRC64，本地删除前核对 SHA256。首日没有过期对象，实际删除数为 0；三天边界、手动文件排除和重复执行已用模拟数据验证。

## 4. 日常值守

以下为生产服务器**只读**命令。要判定某日成功，应同时看到对应日期清单中的 `state=success`、`local_verified`、`cloud_verified` 和 `finished`。timer 处于 `active (waiting)` 只表示在等待下一次触发。

```bash
systemctl list-timers --all yigongbao-mysql-backup.timer --no-pager
systemctl show yigongbao-mysql-backup.service -p Result -p ExecMainStatus
day=$(TZ=Asia/Shanghai date +%F)   # 核查历史日期时改填 YYYY-MM-DD
base=/var/backups/yigongbao/mysql
cat "$base/manifests/$day.json"
tail -n 20 "$base/logs/backup-$day.jsonl"
journalctl -u yigongbao-mysql-backup.service --since "$day 00:00:00" --no-pager
df -h "$base"
```

**获准手动首备或重试时**，执行 `systemctl start yigongbao-mysql-backup.service`，然后按上面的步骤核对。手动触发会运行完整上传和过期清理。首次部署在首备确认后执行 `systemctl enable --now yigongbao-mysql-backup.timer`；日常检查或同日重试无需重复启用。

## 5. 首备验收记录

| 项目 | 2026-11-30 实测结果 |
|---|---|
| 过程 | 11:26:39 开始，11:26:53 本地验证完成，11:26:56 云端验证及本轮任务完成。尝试 1 次 |
| 文件名 | `yigongbao-2026-11-30-070b9b9942d4443eb42bbcfef77849d3.7z`。服务器位于 `dumps/`，COS 位于专用前缀下 |
| SQL | 93 张基础表；232,305,269 字节；SHA256 `7f830d93df7816dea10281a34dd0fe8c78d4e133c178c000e03aa8880f69de9b` |
| 加密包 | 19,563,261 字节；SHA256 `14345af41888b67ea07c2a7ee6a3cd0b4e530578f65df15c19cf714cbf9b4224` |
| 云端校验 | CRC64 `4311192675493124485`；签名回读 SHA256 相同，匿名读取 403 |
| 清单 | `/var/backups/yigongbao/mysql/manifests/2026-11-30.json`，最终 `state=success`，无过期备份 |

## 6. Windows 本机双副本恢复

**操作边界**　所有建库、导入和数据查询均在开发电脑的 Windows 原生 MySQL 上执行。生产服务器只提供已有归档、清单及指定对象的 GET 请求签名。整个演练无需连接生产数据库，也无需启动 Docker。

### 6.1 独立下载和解密

1. 在 Windows 本机 D 盘建立独占目录，NTFS 权限仅授予当前操作用户和 SYSTEM；在其中建立 `server/` 和 `cos/`。从生产端读取目标日期的成功清单，核对库名、桶、对象键、归档名和哈希。本次使用第 5 节中的首备。
2. 通过 SFTP 下载 `/var/backups/yigongbao/mysql/dumps/<归档名>` 到 `server/`。沿用操作机的专用 SSH 信任文件 `~/.ssh/known_hosts.yigongbao-prod` 和严格主机密钥检查，主机核验记录见[原生部署实施记录](PRODUCTION_DEPLOYMENT_RECORD_2026-11-29.md)。
3. 通过限定到同一对象的签名 HTTPS GET，直接从 COS 下载到 `cos/`。核对 HTTP 200、`Content-Length` 和 `x-cos-hash-crc64ecma`。两个目录内的归档分别计算 SHA256，各自对比清单。
4. 用 Windows 7-Zip **分别**解出 `server/yigongbao.sql` 和 `cos/yigongbao.sql`。通过口令提示输入，避免把密码放入命令行、历史记录或日志。分别核对 SQL 字节数和 SHA256。下列 PowerShell 示例在受限演练目录运行；变量取自该次清单。

```powershell
$m = Get-Content -Raw -Encoding utf8 .\first-backup-manifest.json | ConvertFrom-Json
foreach ($source in 'server', 'cos') {
    $archive = Join-Path $source $m.archive
    if ((Get-Item $archive).Length -ne $m.bytes -or
        (Get-FileHash $archive -Algorithm SHA256).Hash -ne $m.sha256) { throw "$source 归档不匹配" }
    if (Test-Path (Join-Path $source 'yigongbao.sql')) { throw "$source 已有明文，请检查工作目录" }
    & 'C:\Program Files\7-Zip\7z.exe' x "-o$source" $archive 'yigongbao.sql'
    if ($LASTEXITCODE) { throw "$source 解密失败" }
    $sqlFile = Join-Path $source 'yigongbao.sql'
    if ((Get-Item $sqlFile).Length -ne $m.sql_bytes -or
        (Get-FileHash $sqlFile -Algorithm SHA256).Hash -ne $m.sql_sha256) { throw "$source SQL 不匹配" }
}
```

### 6.2 导入与逐表验收

1. 固定使用 `mysql.exe --protocol=TCP --host=127.0.0.1 --port=3307`。先执行 `SELECT VERSION(), @@port, @@version_compile_os, @@server_uuid;`。本次实测为 **8.0.45 / 3307 / Win64**。记录实例 UUID，两次导入前均复核。
2. 分别扫描两份 SQL，确认是单库导出，并检查 `USE`、跨库限定、切换数据库或修改全局配置的语句。各自提取建表名和每张表的预期记录数。解析批量 INSERT 时按 **VALUES 顶层元组**计数，忽略字符串内的逗号、括号及转义字符；每条 INSERT 可能包含多行记录。
3. 创建两个全新的本机库 `yigongbao_restore_server_20261130` 与 `yigongbao_restore_cos_20261130`，字符集 `utf8mb4`、排序规则 `utf8mb4_unicode_ci`。重做演练应使用新的空库名。分别创建仅限各自演练库的临时本机账号。导入连接先以 `SELECT DATABASE(), @@port, @@version_compile_os, @@server_uuid;` 核对目标。
4. server 库只导入 server 来源的 SQL，cos 库只导入 cos 来源的 SQL。用客户端二进制标准输入读取原文件，参数使用 `--database=<目标库> --binary-mode --local-infile=0 --skip-reconnect --default-character-set=utf8mb4`。遇错误记录退出码及行号并中止。保持归档原貌，避免再执行发布增量或历史修复脚本。
5. 对每个库，从 `information_schema.tables` 取本库 `BASE TABLE` 的完整名称集合，与对应 SQL 比对。逐表执行 `SELECT COUNT(*)`，与对应导出的元组数比较。再对两库同名表执行 `CHECKSUM TABLE ... EXTENDED` 并比较结果，输出 CSV。通过条件为两次导入退出码均为 0，表名完整，四组逐表行数相等，两库逐表校验和全部一致。
6. 删除临时导入账号。确认清单、归档和报告完整后，清除两个演练目录中的明文 SQL。按本次授权保留两个本机恢复库、两份加密归档和脱敏报告，供复核。

### 6.3 实测结果及留存证据

| 独立来源 | 本机恢复库 | 导入用时 | 基础表 | 总行数 |
|---|---|---:|---:|---:|
| 生产服务器归档（SFTP） | `yigongbao_restore_server_20261130` | 16.78 秒 | 93 | 607,569 |
| COS 对象（签名 HTTPS GET） | `yigongbao_restore_cos_20261130` | 16.08 秒 | 93 | 607,569 |

2026-11-30 **11:50:09** 完成逐表验收，差异 **0**。两库均有 `order_main` **4,125** 行、`production_record` **3,393** 行、`production_product` **6,934** 行。本结果验证了这份 MySQL 8.4.13 导出在 Windows MySQL 8.0.45 上的恢复；后续备份需按各自清单和 SQL 重新核验。

本机留存目录为 `D:\01_Project\02_Personal\.mysql-restore-check-1796010414753\`。其中 `first-backup-manifest.json` 为首备清单，`table-comparison.csv` 为 93 张表的两份导出行数、两库实际行数、校验和及匹配结果，`restore-result.json` 为演练摘要。`server/`、`cos/` 各保留独立下载的加密归档。生产数据归档和明文 SQL 均不纳入代码仓库。
