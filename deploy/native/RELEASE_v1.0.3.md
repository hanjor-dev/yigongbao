# 医工宝 v1.0.3 生产更新说明书

> **现网已完成发布和编号修复，禁止重放全量 JOYE 重编。** 北京时间 2026-12-14 21:30:00 前正式创建的订单展示 14 位原流水号。恰好在该时刻或之后正式创建的订单继续使用 15 位 JOYE 编号，包括草稿转正式单。
>
> 查阅顺序为 [12 月 14 日发布实录](#release-1214)、[12 月 15 日修复及当前验收](#repair-1215)、[备份与待验项](#evidence)。第 1～8 节保留原 v1.0.2 升级流程，仅供回溯。现网日常检查只用第 10.3 节的 SELECT。

依据 [上次实施记录](PRODUCTION_DEPLOYMENT_RECORD_2026-11-29.md) 和 [增量清单](../../update_deploy_sql/README.md)。已有库使用 upgrade，禁止运行 init、ddl.sql、init.sql 或重放 01～08。

**12 月 14 日原发布顺序**　冻结版本、构建上传 → 核对清单 → 维护停写 → 完整备份并校验 → A 批 → 启动新版后端 → B 批 → 停 Java、切换 PC 和 H5 → 归并成品 → 重编 JOYE → 启动验收、开放业务。两份历史脚本最后串行执行。

**本次范围**　不再安排测试机演练、重建副本或发布前试恢复。保留第 6 节两份历史脚本在正式窗口内的提交前检查、一次正式提交和提交后核验。不得将凌晨归档代替本次停写后的完整备份。

| 批次 | 按顺序执行 | 排除项 |
|---|---|---|
| A（7 份） | 09、10、12、13、14、17、18 | 无，7 份原始脚本完整执行 |
| B（3 份） | 11、15、16 | 不重复执行 A 批 |
| 最后两项 | repair-production-merged-products.sql → local-recode-joye-order-code.sql | 不交给编号执行器 |

12 号脚本随 A 批上传并执行，将启用、未删除的 `imaging.viewer.base_url` 从旧版默认地址 改为 `http://view.yigongbao.com.cn:8080/#/aiView`。脚本仅精确匹配旧值，保留自定义地址及禁用、已删除记录。

**18 号完整执行。** 原脚本创建大屏表、配置字典与参数、设置「设计大屏管理」菜单，并为超级管理员（`admin`）、设计管理员（`designer-manager`）、公司管理员（`company-admin`）补齐菜单授权。已有授权不重复插入。

本次不在 Nginx 中新增大屏访问限制，不改代理或阅片器静态目录。菜单授权只控制后台管理入口。新版设计大屏概览接口仍免登录且可返回患者姓名，保留此项风险记录。

## 发布依据（只读检查记录，无需重做）

2026-12-14 20:22（北京时间）核对生产机。以下是当时快照，正式发布使用停写后的基线。

- v1.0.2，Java、MySQL、Redis、Nginx 均运行。Java 仅监听回环 8082，堆 2～4 GiB。内存总量 7.4 GiB、可用 2.9 GiB，无 Swap，磁盘可用 35 GB。避免新旧 Java 并行。
- MySQL 8.4.13，93 张 InnoDB 表，展示号 varchar(12)，未见新模型表、JOYE 映射表和同名过程。订单 4,850、流转卡 4,098、成品 8,476，比验证副本分别多 47、29、72。历史补录 668 件及 58 张特殊出库卡主要特征与副本一致。
- 03:10 备份清单显示本地及 COS 校验成功，本地归档哈希复核一致。原始 SQL 的 SHA256 为 `FA4A8C6867FE03EF6CB4B0FFE28E236129F1C988C32C88E3C1E69FA1D00135A1`，与已验证副本一致。
- 已有构建记录中基础模块 352 项测试有 39 项失败、9 项错误，与 v1.0.2 的失败清单一致。完整 Maven 测试未通过，不能将此前跳过测试的构建视为本次测试通过。构建失败时保留报告并暂停上传。

### 已完成的历史数据验证（仅供对照）

归并 SQL 实测 SHA256 为 `23313B04D1A8E432A53246942000405DE76545991680DB63ABA39F720563BF82`。发布前核对实际字节，发生变化须查明原因并重新验证。旧轮次未覆盖本轮规则，不能在旧脚本已归并的库上直接重跑来恢复重量，已有模型映射会被跳过。先确认生产基线，若已执行旧脚本则停止并单独制定修复方案。

本次沿用已验证的 12 号和 18 号完整脚本。以下数据仅供对照，正式验收以生产停写后的基线和本批回执为准。

| 指标 | 升级前 | 旧脚本复验 | 本轮复验 |
|---|---:|---:|---:|
| 归并卡 / 待核卡 | — | 484 / 60 | 543 / 1 |
| 有效成品 / 软删除件 | 8,404 / 0 | 7,699 / 705 | 7,605 / 799 |
| 保留件由正重量变空 / 完整分件求和 | — | 356 / 16 | 0 / 46 |
| 合格数调整 / 已有文件引用清空的卡 | — | 372 / 52 | 430 / 83 |

- 表与行数从 93 表、682,929 行变为 100 表、689,442 行。4,069 张卡状态无变化，542 张总件数变化。新增处理的两组已出库卡各 29 张，分别由 79 件归为 35 件、80 件归为 30 件。另补 45 号卡的模型。合计涉及原件 1,573 件，保留 774 件，新增模型关联 1,575 条，含两条无对应旧件的模型。原件编号、UDI 码、质检结果、出入库时间及历史重量核对无差异。
- 370 件继承原重，含上轮被清空的全部 356 件。46 件逐件核对分件合计一致。202 件沿用单件值，其中 77 件原本为空。另 156 件全组无称重记录，仍为空。confirmed_weights=0 仅说明没有单独人工核重写入。
- 归并预演、提交和测试库重复提交各约 17 秒。重复提交返回 NO_ELIGIBLE_CHANGES，READY=0，待核 1。JOYE 重编 4,803 单，新旧映射差异均为 0，重复号 0，设计包及生产记录匹配改名各 0，复查 to_recode=0。
- 重启隔离应用后配置接口及三个大屏接口业务码均为 200。测试机原有 PC、H5、阅片入口 HTTP 200。仍需按第 7 节进行登录态业务验收及文件再生成核验。

## 1. 执行约定与发布前检查

- 仅在取得正式发布授权后执行第 2～7 节。先核对生产目标及当时状态。只读检查不开维护、不运行发布脚本。第 8 节只在实际回退时使用。
- PowerShell 在 Windows 后端仓库根目录运行，Bash 在已核实目标的 root 交互终端运行。保持同一会话，逐块执行。任一错误、校验不符或业务回执异常立即停止，保持维护，转第 8 节。代理应记录当前步骤、主机、目录、退出码和校验结果。断线先查服务、进程、数据库及日志，不能从头重复执行。
- 发布前对照上次实际提交（后端 8eee8c08、PC d10ad186、H5 67054433）和 v1.0.2 标签检查差异，特别核实 H5 分叉。冻结三端准确提交和依赖锁文件，使用干净发布副本。本文审查时后端 e888067f、PC 5a62314、H5 351956e，仅作对照。确认 PC 开发代理、H5 自动生成文件和随版本发布的 SQL 清单。
- JOYE 脚本已随本次归档。下文从该目录取件，缺失时先从 [已跟踪脚本](../../sql/local-recode-joye-order-code.sql) 核对补齐，两个副本只执行一次。核对 [算法和影响范围](../../sql/README-joye-order-code.md)。当前审查 SHA256 为 `65AEE319DEDE16E4C81A99456B6D1090BCDFF8029792A825E78B45406855D9C6`。若内容变化，暂停并核对脚本来源和变更。
- 使用本机专用信任文件 `~/.ssh/known_hosts.yigongbao-prod`，SSH 和 SCP 均启用严格校验。生产 ED25519 指纹与受控运维记录比对。不符即停。保留原主站 PC/H5 分流、TLS、消息和设备 WebSocket。

```bash
hostname
date -Is
free -h
df -h /home/app /var/lib/mysql /var/backups
systemctl is-active yigongbao-native mysqld redis-yigongbao nginx
systemctl list-timers --all yigongbao-mysql-backup.timer
ss -lntp
grep '^APP_VERSION=' /home/app/yigongbao-native/yigongbao-native-java-8082/runtime.env
grep -E 'listen |server_name |root |location |proxy_pass ' /etc/nginx/nginx.conf
mysql --protocol=SOCKET -uroot -p -D yigongbao -e "SELECT DATABASE(),@@hostname,@@server_uuid,@@port,VERSION(),CURRENT_USER(); SHOW TABLES LIKE 'joye_local_order_code_map_v1'; SHOW PROCEDURE STATUS WHERE Db=DATABASE() AND Name='joye_local_recode_v1';"
```

核实 MySQL 8、目标库、socket、本机 3306 和账户权限（含例程、临时表、索引和 DDL）。若有同名过程或映射表，先查明上次执行进度，保存定义和映射，避免覆盖。按首页 A、B 清单核对结构、索引、参数和执行记录，禁止直接通跑 09～18。若已执行部分脚本，先暂停并核对回执，避免重复写入。计划中不得漏掉两份历史脚本。

## 2. 构建并上传（Windows PowerShell）

需要 JDK 21、Maven、Node、npm、tar、OpenSSH。预先核对 SSH 主机指纹。构建机使用已核准的生产构建环境，确认两端同源 /yi、PC 通知使用 wss，排除开发地址。先完成项目测试，构建失败即停。

```powershell
$ErrorActionPreference = 'Stop'
$target = Read-Host '核实后的 root@目标主机'
$rootDir = (Get-Location).Path
$batch = 'ygb-v103-' + (Get-Date -Format yyyyMMdd-HHmmss)
$outDir = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP $batch)).FullName
mvn -f yigongbao-parent/pom.xml -pl yigongbao-boot -am clean package
if ($LASTEXITCODE) { throw 'Backend build failed' }
$jar = @(Get-ChildItem yigongbao-parent/yigongbao-boot/target/yigongbao-boot-*.jar)
if ($jar.Count -ne 1) { throw 'Check executable JAR' }
Copy-Item $jar[0].FullName "$outDir/app.jar"
foreach ($client in @('PC','H5')) {
    Push-Location (Join-Path $rootDir "../医工宝前端$client")
    try {
        npm ci
        if ($LASTEXITCODE) { throw 'npm ci failed' }
        npm run build
        if ($LASTEXITCODE -or !(Test-Path dist/index.html)) { throw 'Build failed' }
        if ($client -eq 'PC' -and !(Test-Path dist/version.json)) { throw 'Missing version.json' }
        tar -czf "$outDir/$client.tgz" -C dist .
        if ($LASTEXITCODE) { throw 'Packaging failed' }
    } finally { Pop-Location }
}
$joye = 'local-recode-joye-order-code.sql'
if ((Get-FileHash "update_deploy_sql/$joye").Hash -ne (Get-FileHash "sql/$joye").Hash) { throw 'Review recode copies' }
Copy-Item "update_deploy_sql/$joye", 'update_deploy_sql/repair-production-merged-products.sql', 'sql/check-order-public-code-column-settings.sql' -Destination $outDir
$lines = Get-ChildItem $outDir -File | ForEach-Object { (Get-FileHash $_.FullName).Hash.ToLowerInvariant() + ' *' + $_.Name }
[IO.File]::WriteAllText("$outDir/SHA256SUMS", ($lines -join "`n") + "`n", [Text.Encoding]::ASCII)
$lines
$batch
ssh $target "umask 077 && mkdir $batch"
if ($LASTEXITCODE) { throw 'Remote directory failed' }
foreach ($item in Get-ChildItem $outDir -File) {
    scp $item.FullName "${target}:$batch/"
    if ($LASTEXITCODE) { throw 'Upload failed' }
}
# 从仓库直接上传原始 SQL，不生成裁剪版。
$ids = @('09','10','12','13','14','17','18')
if ((Get-FileHash 'update_deploy_sql/18_2026-12-09-design-screen.sql').Hash -ne "893A07C4D9BE51F9B46ACAD8231B02DF3539436640D3069DEC110CE559EE84AB") { throw 'Review SQL 18 source' }
./deploy/native/upload-release-sql.ps1 -Target $target -Mode upgrade -Numbers $ids
./deploy/native/upload-release-sql.ps1 -Target $target -Mode upgrade -Numbers @('11','15','16')
```

分别记录输出的主包目录名以及 A、B 两个 yigongbao-sql- 开头的目录名。每一个目录都有独立清单，保留本机输出用于比对。

## 3. 暂存与校验（服务器 Bash）

```bash
set -euo pipefail
umask 077
read -rp '主包目录名: ' batch
read -rp 'A 批目录名: ' a
read -rp 'B 批目录名: ' b
[[ $batch =~ ^ygb-v103-[0-9]{8}-[0-9]{6}$ && $a =~ ^yigongbao-sql-[0-9a-f]{32}$ && $b =~ ^yigongbao-sql-[0-9a-f]{32}$ && $a != "$b" ]]
R="$HOME/$batch"
A="$HOME/$a"
B="$HOME/$b"
J=/home/app/yigongbao-native/yigongbao-native-java-8082
D="/home/app/yigongbao-native/backups/$batch"
F="/home/app/.$batch"
db=(mysql --protocol=SOCKET -uroot -p --default-character-set=utf8mb4 -D yigongbao)
cd "$R"
sha256sum -c SHA256SUMS
bash "$A/run-release-sql.sh" upgrade plan yigongbao
bash "$B/run-release-sql.sh" upgrade plan yigongbao
test "$(cut -c67-68 "$A/SHA256SUMS" | paste -sd, -)" = '09,10,12,13,14,17,18'
test "$(cut -c67-68 "$B/SHA256SUMS" | paste -sd, -)" = '11,15,16'
printf '%s  %s\n' '893a07c4d9be51f9b46acad8231b02df3539436640d3069dec110ce559ee84ab' "$A/18_2026-12-09-design-screen.sql" | sha256sum -c -
mkdir -p "$(dirname "$D")"
mkdir "$D" "$F"
printf '%s\n' "$R" "$A" "$B" "$J" "$D" "$F" > "$D/paths.txt"
for pair in PC:dist H5:h5; do
  site=${pair#*:}
  test -d "/home/app/$site" && test ! -L "/home/app/$site" || exit 1
  mkdir "$F/$site"
  tar --no-same-owner -xzf "$R/${pair%:*}.tgz" -C "$F/$site"
  chmod -R a+rX,go-w "$F/$site"
  test -s "$F/$site/index.html"
done
test -s "$F/dist/version.json"
stat -c '%d %n' "$F" /home/app/dist /home/app/h5
"${db[@]}" < check-order-public-code-column-settings.sql > "$D/columns-before.log"
```

确认三份清单与构建机一致，两个前端目录和 F 的设备号一致，检查静态资源引用、可读权限及 SELinux 标签。若前端使用软链接或独立挂载点，停止并按实装方式调整切换方案。F 为 root 私有暂存目录，切出后再核验 Nginx 用户可读。若换终端，依据 paths.txt 重新设置上述变量、db 数组及工作目录，勿重复建目录。

## 4. 进入维护并建立恢复点

通过已验证的维护入口限制主站、移动端、设备、阅片写入及直连，仅保留验收人员和 SSH。暂停其他写入方、同步和定时任务，确认旧客户端无法提交。避开每日 03:10 备份；如可能跨窗口，记录 timer 状态，暂停 timer 并等待正在执行的备份正常结束。记录恢复各入口的反向步骤。无法可靠停写就停在此处。

```bash
systemctl stop yigongbao-native
test "$(systemctl is-active yigongbao-native || true)" = inactive
systemctl is-active yigongbao-mysql-backup.timer > "$D/timer.state" || true
if grep -qx active "$D/timer.state"; then systemctl stop yigongbao-mysql-backup.timer; fi
[[ $(systemctl show -p ActiveState --value yigongbao-mysql-backup.service) == inactive ]]
cp -a "$J/app.jar" "$J/runtime.env" "$J/config" /etc/nginx "$D/"
cp -a /home/app/dist /home/app/h5 "$D/"
"${db[@]}" -e "SELECT DATABASE(),@@server_uuid; SELECT COUNT(*) FROM order_main; SELECT COUNT(*) FROM production_record; SELECT COUNT(*) FROM production_product; SHOW PROCESSLIST;" > "$D/baseline.log"
cat "$D/baseline.log"
"${db[@]}" -BN -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE'" > "$D/table-count"
"${db[@]}" -BN -e "SELECT id,status,HEX(config_value) FROM sys_config WHERE config_key='imaging.viewer.base_url' ORDER BY id" > "$D/viewer-before.tsv"
"${db[@]}" -BN -e "SELECT role_id,resource_id FROM sys_role_resource ORDER BY role_id,resource_id" > "$D/roles-before.tsv"
```

确认实例、停写和备份任务空闲后，制作当前窗口专属恢复点。每日归档可能复用当天较早数据。另记录 Redis 持久化状态和现有恢复点，避免清空会话、队列或整库缓存。

```bash
mysqldump --protocol=SOCKET -uroot -p --single-transaction --quick --no-tablespaces --set-gtid-purged=OFF --routines --events --triggers --hex-blob --default-character-set=utf8mb4 yigongbao | gzip > "$D/before.sql.gz"
gzip -t "$D/before.sql.gz"
test -s "$D/before.sql.gz"
test "$(cat "$D/table-count")" -gt 0
test "$(gzip -dc "$D/before.sql.gz" | grep -c '^CREATE TABLE ')" = "$(cat "$D/table-count")"
gzip -dc "$D/before.sql.gz" | tail -n 5 | grep -F -- '-- Dump completed on'
for file in app.jar runtime.env config/application-native-prod.yml nginx/nginx.conf dist/index.html h5/index.html; do
  test -s "$D/$file"
done
find "$D"/{app.jar,runtime.env,config,nginx,dist,h5,before.sql.gz,baseline.log,table-count,viewer-before.tsv,roles-before.tsv} -type f -print0 | sort -z | xargs -0 sha256sum > "$D/rollback.sha256"
sha256sum -c "$D/rollback.sha256"
```

备份校验全部通过后，将本批恢复点安全保存至受控备份位置并记录路径。禁止放在站点目录。第 3 节须保持 pipefail，导出、压缩、表数、完成标记或文件校验任一失败都不得进入 A 批。上述检查只验证归档完整性，实际需要回退时才按第 8 节恢复。参见[备份恢复手册](MYSQL_BACKUP_AND_RESTORE_RUNBOOK.md)。

## 5. 先更新结构和应用，再更新列配置

### 5.1 A 批与后端

```bash
bash "$A/run-release-sql.sh" upgrade apply yigongbao
cat "$A/migration-run/status.tsv"
check_viewer() {
  "${db[@]}" -BN -e "SELECT config_value FROM sys_config WHERE config_key='imaging.viewer.base_url' AND status=1 AND is_deleted=0 ORDER BY id" > "$1"
  diff -u <(printf '%s\n' 'http://view.yigongbao.com.cn:8080/#/aiView') "$1"
}
check_viewer "$D/viewer-after-A.tsv"
check_screen_roles() {
  "${db[@]}" -BN -e "SELECT r.role_code,COUNT(*) FROM sys_role r
    JOIN sys_role_resource rr ON rr.role_id=r.id
    JOIN sys_resource res ON res.id=rr.resource_id
    WHERE r.is_deleted=0 AND res.is_deleted=0 AND res.resource_code='DesignScreenManage'
      AND r.role_code IN ('admin','company-admin','designer-manager')
    GROUP BY r.role_code ORDER BY BINARY r.role_code" > "$1"
  diff -u <(printf '%s\t1\n' admin company-admin designer-manager) "$1"
}
check_screen_roles "$D/screen-roles-after-A.tsv"
"${db[@]}" <<'SQL'
SHOW CREATE TABLE production_product_model;
SHOW COLUMNS FROM order_modification_apply LIKE 'modification_diff';
SELECT config_key,config_value FROM sys_config WHERE is_deleted=0 AND (config_key LIKE 'design.screen.%' OR config_key LIKE 'production.screen.%');
SELECT table_name,column_name,index_name FROM information_schema.statistics WHERE table_schema=DATABASE() AND seq_in_index=1 AND
 ((table_name='design_package_file' AND column_name='file_id') OR (table_name='production_record' AND column_name='flow_card_file_url'));
SHOW CREATE TABLE order_main;
SELECT * FROM data_migration_history WHERE migration_key='017_rebuild_body_part_all_categories';
SELECT COUNT(*) FROM rebuild_body_part_category;
SHOW TABLES LIKE 'design_screen_%';
SQL
```

逐份核对 OK 和同目录日志。09 成品模型主键与唯一键齐全，10 为 MEDIUMTEXT 或 LONGTEXT。12 执行后应只有一条启用且未删除的阅片配置，值为上述域名地址。若不符，暂停并核对原配置及脚本回执，不强制覆盖自定义值。13 两个首列索引可用。14 展示号能容纳 15 位且函数唯一索引保护已软删除的新号。17 首次执行会补齐字典 13 全部启用分类，复核原有限制及管理配置。18 核对三张大屏表、字典 10.23、九项参数和设计大屏管理菜单。三个目标角色应各有一条有效菜单关联，按最终关联核验，不要求本次恰好新增三条。缺失或重复时暂停，检查角色、菜单及脚本回执。默认生产大屏 today、轮播关闭、间隔 30 秒，设计刷新 30 秒，视频上限 500 MB。

```bash
test "$(grep -c '^APP_VERSION=' "$J/runtime.env")" = 1
grep -qx 'APP_VERSION=v1.0.2' "$J/runtime.env"
install -o root -g root -m 0644 "$R/app.jar" "$J/app.jar.v103"
cmp "$R/app.jar" "$J/app.jar.v103"
mv -T "$J/app.jar.v103" "$J/app.jar"
sed -i 's/^APP_VERSION=v1\.0\.2$/APP_VERSION=v1.0.3/' "$J/runtime.env"
chown root:root "$J/runtime.env"
chmod 0600 "$J/runtime.env"
grep -Fx 'APP_VERSION=v1.0.3' "$J/runtime.env"
systemctl start yigongbao-native
journalctl -u yigongbao-native -n 60 --no-pager
```

等待 Started YigongbaoApplication，核实 prod,native-prod、127.0.0.1:8082、堆 2～4 GiB、直接内存上限 512 MiB。保留数据库、Redis、邮件、旧库、COS、APP_SIGN_SECRET 和本地备份端当前使用的 BACKUP_SHARED_HMAC_SECRET。PC 登录版本取自后端，Maven 文件名可仍为 1.0.0。检查后台任务没有向外发送消息或开始写入。

```bash
curl -fsS 'http://127.0.0.1:8082/api/system/config/key?key=captcha.cooldown.seconds'
```

### 5.2 B 批与 PC、H5 切换

确认业务码 200，新版已接管、所有旧写入端已退出。11 依赖新版本列兼容逻辑，15、16 依赖合并后的列。核实五套默认配置 original_columns=1、virtual_columns=0，检查个人设置异常、表头与列宽。

```bash
bash "$B/run-release-sql.sh" upgrade apply yigongbao
cat "$B/migration-run/status.tsv"
"${db[@]}" < "$R/check-order-public-code-column-settings.sql" > "$D/columns-after.log"
cat "$D/columns-after.log"
check_viewer "$D/viewer-after.tsv"
"${db[@]}" -BN -e "SELECT role_id,resource_id FROM sys_role_resource ORDER BY role_id,resource_id" > "$D/roles-after.tsv"
check_screen_roles "$D/screen-roles-after-B.tsv"
diff -u "$D/roles-before.tsv" "$D/roles-after.tsv" > "$D/roles.diff" || test "$?" = 1
cat "$D/roles.diff"
```

对照 roles.diff 核实角色资源差异，只允许为上述三个角色补齐 DesignScreenManage 关联。已有授权齐全时差异可为空。发现删除或其他新增授权时暂停核查。核验通过后再次停止 Java，直至两份历史操作全部结束。维护限制持续生效。

```bash
systemctl stop yigongbao-native
test "$(systemctl is-active yigongbao-native || true)" = inactive
for site in dist h5; do
  test ! -e "$F/old-$site"
  mv -T "/home/app/$site" "$F/old-$site"
  if ! mv -T "$F/$site" "/home/app/$site"; then
    mv -T "$F/old-$site" "/home/app/$site"
    exit 1
  fi
  runuser -u nginx -- test -r "/home/app/$site/index.html"
done
nginx -t
```

若工作用户不同，按实际工作用户替换 nginx。第二端失败时按第 8 节恢复已切换端。只切换静态目录，不重载 Nginx。

## 6. 最后两项全库历史更新（严格串行）

保持 Java、设备及后台写入停止。每次调用用新连接，输入本机 MySQL root 密码。禁止 --force。观察日志时保护订单信息。两个脚本独立提交，任何一步结果异常都停在当前阶段，勿以退出码代替回执。

### 6.1 全库归并历史生产成品

先归并，保留旧号便于定位异常。脚本按实际订单流水号和主键关联。全库模式没有订单过滤，只自动处理 READY。排除已删除记录及加工申请卡，已有映射、无需归并和缺少依据的卡分别记录。归并会软删除部分旧件，保留历史模型和重量快照，清除受影响的流转卡文件引用，需核验重新生成。

```bash
cd "$R"
sha256sum -c SHA256SUMS
merge=repair-production-merged-products.sql
{ echo 'SET @merge_apply=0, @merge_apply_all=1, @merge_order=NULL;'; cat "$merge"; } | "${db[@]}" --batch > "$D/merge-preview.tsv"
tail -n 2 "$D/merge-preview.tsv"
```

确认 PREVIEW。保留原始回执，导出待核卡、按保留件去重的重量统计和即将失效的文件清单。下列命令在第 6.1 节同一会话执行。

```bash
awk -F '\t' 'NR==1{print;next} $3!~/^[0-9]+$/{exit} $5!="READY"{print}' "$D/merge-preview.tsv" > "$D/review.tsv"
awk -F '\t' '$3=="READY" && !seen[$6]++ {n[$20]++} END {for (k in n) print k,n[k]}' "$D/merge-preview.tsv"
awk -F '\t' '$3=="READY" && ($20=="WEIGHT_PENDING" || ($12==$6 && $19+0>0 && $21=="NULL")) {print}' "$D/merge-preview.tsv" > "$D/weight-risk.tsv"
test ! -s "$D/weight-risk.tsv"
"${db[@]}" -BN -e "SELECT id FROM production_record WHERE flow_card_file_url IS NOT NULL" > "$D/files-before.ids"
awk -F '\t' 'FILENAME==ARGV[1]{has[$1]=1;next} $5=="READY" && ($3 in has){print $3,$2}' "$D/files-before.ids" "$D/merge-preview.tsv" > "$D/regenerate.txt"
wc -l "$D/regenerate.txt"
```

逐项确认后才能提交。若风险清单非空、出现新增待核项或下列依据变化，先暂停，逐件核对，禁止强制放行。

1. 仅首模型为较早创建、唯一有正重量的原件，其余全部为 2026-11-29 00:25:14 补录件（ID 6172～6839、无创建人、无重量和 UDI）时继承原重。完整分件称重按组求和，未称重不填零。
2. 仅脚本列出的 58 张已出库卡放宽多条出库记录限制。仍检查合格计数、编号、质检凭据、出入库时间和人员、无 UDI 等。第一组核对补录数量，第二组逐件有重量且无补录。保留旧件追溯记录，不能再次出入库。
3. PR-000045 核对建卡时白色设计 70 与后续透明设计 79 的文件、顺序和时间。原件 63 保持 6.73 g，按设计 70 关联 105、106、107，成品数仍为 1。
4. PR-000950 涉及设计拆分，保留原件 1689、121.15 g 和原卡。登记 VERIFY_HISTORICAL_MANIFEST，待业务提供建卡清单和拆分依据后另行处理。本版显式跳过，勿用单卡手工映射绕过。

```bash
{ echo 'SET @merge_apply=1, @merge_apply_all=1, @merge_order=NULL;'; cat "$merge"; } | "${db[@]}" --batch > "$D/merge-apply.tsv"
tail -n 2 "$D/merge-apply.tsv"
```

接受 APPLIED 且 repaired_cards 与预演一致，或预演确实无可写项时的 NO_ELIGIBLE_CHANGES。记录 saved_models、retired_product_rows、confirmed_weights。NO_WRITE_*、ROLLED_BACK_* 或数量不符即停。对 cards_awaiting_review 非零的批次，按日志逐卡核对归档设计包、数量、编号、UDI、质检、出入库和重量。依[脚本头说明](../../update_deploy_sql/repair-production-merged-products.sql)在专用连接指定 @merge_order、预演并填入已核实的临时表，逐单处理。依据不足时列明卡号及原因，保持待处理状态，禁止猜测映射。复跑预演确认 READY 为 0，检查已有映射。若仅剩需历史清单的卡，单独登记卡 ID 和调查依据。JOYE 按订单主键处理展示号，独立于成品模型归并。核实待核卡保持原状，确认编号批次拟变更的包号可追溯，再继续独立的编号批次。归并验收仍须列出待核项。

执行以下只读数据核验和归并复查。核对回执及待核卡，要求 READY=0、两项异常计数均为 0。生产无需重复提交。将 regenerate.txt 交给业务负责人，恢复后按清单重新生成并逐张核对可打开、件数、模型和重量正确，记录失败项。SQL 清空引用不会生成新文件。

```bash
{ echo 'SET @merge_apply=0, @merge_apply_all=1, @merge_order=NULL;'; cat "$merge"; } | "${db[@]}" --batch > "$D/merge-after.tsv"
tail -n 2 "$D/merge-after.tsv"
"${db[@]}" -e "SELECT COUNT(*) AS invalid_parent FROM production_product_model m LEFT JOIN production_product p ON p.id=m.production_product_id WHERE p.id IS NULL OR p.is_deleted<>0;
SELECT COUNT(*) AS invalid_count FROM production_record r JOIN (SELECT production_record_id,COUNT(*) n FROM production_product WHERE is_deleted=0 GROUP BY production_record_id) x ON x.production_record_id=r.id WHERE r.total_product_count<>x.n;"
```

### 6.2 全库重编历史正式订单 JOYE 展示号（已停用）

> 以下为 12 月 14 日的一次性历史操作。12 月 15 日后不得在现网执行，当前验收请转第 10.3 节。

覆盖 order_main 全部正式单（含软删除），保留已合规号码。按创建年月生成 15 位号，并同步精确匹配的设计包号、部分文件名及生产记录包号。真实 order_code、草稿、独立旧库、COS 对象键、既有 PDF 和历史通知保持原值。旧标签和文书可通过映射表追溯。

原文件末尾默认 CALL ... (1) 会写库。下方先检查并截去末尾调用，只加载一次过程定义；此步骤会 DROP/CREATE 同名过程，须已核实其归属。预演使用参数 0，写入使用 1，固定本批种子使两次计算一致。以下步骤在同一 Bash 会话完成。

```bash
joye=local-recode-joye-order-code.sql
sha256sum -c SHA256SUMS
tr -d '\r' < "$joye" > "$D/joye.lf.sql"
test "$(grep -Ec '^[[:space:]]*CALL ' "$D/joye.lf.sql")" = 1
tail -n 1 "$D/joye.lf.sql" | grep -Fx 'CALL joye_local_recode_v1(1);'
sed '$d' "$D/joye.lf.sql" | "${db[@]}"
openssl rand -hex 32 > "$D/joye.seed"
run_joye() {
  local mode=$1 log=$2
  [[ $mode == 0 || $mode == 1 ]] || return 2
  test ! -e "$D/$log" || return 1
  printf "SET @joye_recode_seed='%s'; CALL joye_local_recode_v1(%s);\n" "$(cat "$D/joye.seed")" "$mode" | "${db[@]}" --batch > "$D/$log"
  cat "$D/$log"
}
run_joye 0 joye-preview.tsv
```

核实 target_schema=yigongbao、apply_requested=0、formal_orders=to_recode+already_valid。记录 to_recode、matching_packages、matching_production_records，抽查样例。发现异常 JOYE 前缀、无有效月份、容量或唯一键冲突时停止核实。确认预演后执行最后一次写入。

```bash
run_joye 1 joye-apply.tsv
```

核对 recoded、packages_recoded、production_records_recoded 分别等于上述三项预演数。完成后重新预演及核对映射。

```bash
run_joye 0 joye-after.tsv
"${db[@]}" -e "SELECT COUNT(*) AS mapping_count FROM joye_local_order_code_map_v1; SELECT COUNT(*) AS mismatches FROM joye_local_order_code_map_v1 m LEFT JOIN order_main o ON o.id=m.order_id WHERE o.id IS NULL OR BINARY o.public_order_code<>BINARY m.new_code; SELECT COUNT(*) AS orders FROM order_main; SELECT COUNT(*) AS cards FROM production_record;"
```

要求 to_recode=0、mismatches=0，订单和流转卡总数与停写基线一致。首次建映射表时 mapping_count 应等于 recoded。保留 joye_local_order_code_map_v1 和本批日志。若回执缺失先查现有映射及实际提交结果。DDL 可独立提交，订单与包号的事务回滚无法撤销已完成的成品归并。

## 7. 启动、验收与交付

```bash
systemctl start yigongbao-native
journalctl -u yigongbao-native -n 80 --no-pager
for unit in mysqld redis-yigongbao nginx yigongbao-native; do systemctl is-active "$unit"; done
grep -Fx 'APP_VERSION=v1.0.3' "$J/runtime.env"
curl -fsS 'http://127.0.0.1:8082/api/system/config/key?key=captcha.cooldown.seconds'
curl -fsS 'https://view.yigongbao.com.cn/yi/system/config/key?key=captcha.cooldown.seconds'
```

等待启动完成再执行 curl。维护期间从已放行的验收客户端测试公网入口。逐项记录通过、失败或待验；出现失败先保持维护。

- PC、手机分别打开主域名，核对两个入口、静态资源、刷新、消息及登录。登录后 /yi/system/auth/version 的 data 为 v1.0.3，匿名业务码 401 属预期。检查 PC version.json 和旧页面刷新提示。
- 用映射抽查历史订单、软删除占号、包名与生产记录，核对订单列表单列、虚拟号检索、分享、分机构导出、审批和修改记录。检查成品模型数量、重量、UDI、质检、库存及流转卡再生成。旧号查询使用映射表。
- 验收 PC/H5 部位与项目联动、取消打印审批、设计完单、加工申请默认颜色和包装数量。优先使用已有单据做只读验收。生产需要写入时记录首笔写入时间及单据，按第 8 节的写后回退处理。
- 使用三个目标角色分别重新登录，确认「设计大屏管理」菜单可见且页面可打开。核对设计和生产大屏、视频播放、维度与轮播。检查 COS 历史下载、新生成的阅片二维码是否使用域名和 8080 端口、STL/DICOM 加载、通知和设备 WebSocket、旧库只读查询、备份签名。观察 logs、journal、Nginx 错误、内存和慢查询。
- 验收通过后按原状态恢复备份 timer、同步、设备及业务入口。确认维护解除后真实客户端可用，观察首批订单和下一次备份。记录三端版本、SHA256、SQL 两批及历史回执，按发布流程归档 v1.0.3。保留回退点和脚本的实发副本，明细限受权人员查看。

```bash
if grep -qx active "$D/timer.state"; then systemctl start yigongbao-mysql-backup.timer; fi
systemctl list-timers --all yigongbao-mysql-backup.timer
```

## 8. 失败和回退

**先封闭入口、停应用、保留现场。** 记录失败步骤、数据库已提交状态和两个批次的 status.tsv。若尚未动库和文件，可直接恢复原服务及原调度。若发生过 DDL、列配置或历史写入，先核实数据库兼容性；需要完整撤销时，在独立新库还原停写备份并验证后再切换。禁止直接向非空业务库灌入备份。若已经产生业务写入，先另备当前库和新增文件，核对差异并制定补偿或前向修复方案，禁止直接退回旧快照。

以下仅用于停写以来没有需保留的新业务写入、已决定完整回退的情况。先核对 D、F、J 指向本次批次。检查备份无强制 USE、跨库对象或固定库名依赖；存在此类依赖时按[恢复手册](MYSQL_BACKUP_AND_RESTORE_RUNBOOK.md)另行隔离恢复。回退库暂用新库名，保留失败库用于核查。

```bash
systemctl stop yigongbao-native
sha256sum -c "$D/rollback.sha256"
gzip -t "$D/before.sql.gz"
restore_db="yigongbao_rollback_$(date +%Y%m%d%H%M%S)"
mysql --protocol=SOCKET -uroot -p -e "CREATE DATABASE $restore_db CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
gzip -dc "$D/before.sql.gz" | mysql --protocol=SOCKET -uroot -p --default-character-set=utf8mb4 "$restore_db"
mysql --protocol=SOCKET -uroot -p "$restore_db" -e 'SELECT DATABASE(); SELECT COUNT(*) FROM order_main; SELECT COUNT(*) FROM production_record; SELECT COUNT(*) FROM production_product;'
```

与 baseline.log 比较。确认原 JDBC URL 使用 DB_NAME，检查外部配置、任务和备份是否绑定固定库名。若无法同步指向还原库，先保持维护并解决依赖。以下命令适用于本轮仅替换 JAR、runtime.env 和前端的情况。

```bash
cp -a "$D/app.jar" "$J/app.jar"
cp -a "$D/runtime.env" "$J/runtime.env"
grep -qx 'DB_NAME=yigongbao' "$J/runtime.env"
sed -i "s/^DB_NAME=yigongbao$/DB_NAME=$restore_db/" "$J/runtime.env"
grep -E '^(DB_NAME|APP_VERSION)=' "$J/runtime.env"
for site in dist h5; do
  if test -d "$F/old-$site"; then
    test ! -e "$F/failed-$site"
    if test -e "/home/app/$site"; then mv -T "/home/app/$site" "$F/failed-$site"; fi
    mv -T "$F/old-$site" "/home/app/$site"
  fi
done
nginx -t
systemctl start yigongbao-native
```

若修改过 Nginx 或外部 YAML，启动前先从 D 恢复对应变更文件，Nginx 校验通过后重载。检查 Redis 中受影响的缓存及会话，按应用约定失效或刷新。核实旧版实际连接的数据库、v1.0.2 版本接口、旧订单和 PC/H5。备份任务必须覆盖当前生效库，再恢复原有调度和入口。记录临时库的后续处理计划。

<a id="release-1214"></a>

## 9. 2026-12-14 正式发布实录

以下时间均为北京时间。批次 `ygb-v103-20261214-204141`，由原生 v1.0.2 升至 v1.0.3。生产程序沿用已在隔离副本验证的 JAR，后端源码 `e888067f`，PC `5a62314`，H5 `351956e`。发布标签原指向 `f2462193`，其文件树与后端提交相同。后续文档、SQL 归档和 GitHub 重建没有再次部署生产程序。

### 9.1 操作时间线

| 时间 | 动作与结果 |
|---|---|
| 20:45:10 | 暂存完毕。两端按生产签名重新构建，核对 391 个前端文件、405 个旧版备份文件及 22 个暂存文件。配置副本仅改 APP_VERSION。PC 构建标识 `v_1797252159773`。 |
| 21:29:41 | 再次核对暂存件、备份和正在使用的文件。暂停备份计时器后进入维护。 |
| 21:30:47～21:31:10 | 停 Nginx 和 Java。Nginx 超过 5 秒停止期限后被 systemd 终止，Java 退出码 143。核实两个主进程均已退出、业务端口关闭、没有其他业务库连接及活动事务，才开始备份。 |
| 21:31:16～21:31:19 | 完成停写后的全库导出。核对 93 张表、导出完成标记、压缩完整性、前后业务基线和回退清单。 |
| 21:31:19 后 | A 批 09、10、12、13、14、17、18 全部 OK。替换 JAR 与版本行，21:31:45 新版启动，21:31:47 健康检查通过。 |
| 随后 | B 批 11、15、16 全部 OK。再次停 Java，切换 PC、H5，依次提交归并和 JOYE 重编。 |
| 21:33:27 | 后端及三个大屏接口业务码 200。恢复 Nginx 和备份计时器，维护窗口 **2 分 40 秒**。MySQL、Redis 持续运行。 |
| 21:34:07 前后 | 服务正常，公网 PC、H5 首页及核心 JS、CSS 与实发包一致，API 业务码 200，匿名版本接口业务码 401，阅片入口 HTTP 200。未回退。 |

实际生产包 SHA256 仅用于核对当晚制品。GitHub 重新构建的文件需另记摘要。

| 文件 | SHA256 |
|---|---|
| app.jar | `baa28c2cde24ac07a7323ec340eadeb4f21be5e710c19be381b0a7a1d9a53d36` |
| PC.tgz | `b2ab08875dc1e6e2683156c5deb79d1595b42860edb61c2e16dba054d7c40946` |
| H5.tgz | `04953a12b19486bc93cc986ff6dad615395bcd28b010b83401132ac1bcb5f3aa` |

### 9.2 数据库及业务验收

- 93 → 100 张表。订单 4,859、流转卡 4,105、成品物理记录 8,498，三项总数均未变。展示号列扩至 32 位，修改差异列为 MEDIUMTEXT，文件反查索引 2 个，部位关联 120 条。12 号域名地址验证通过，18 号新增 3 张大屏表、9 项配置、3 条菜单授权。未改 Nginx。五套列表均为 1 个订单列、0 个虚拟列，145 名用户个人列设置未检出异常。
- 归并 APPLIED，548 张卡归并，涉及 1,585 件，保留 781 件、软删除 804 件，新增 1,587 条模型关联，全库有效成品 7,694 件。370 件继承原重，50 件分件求和，204 件沿用单件值，157 件全组未称重。正重量置空、求和差异、孤立关联和流转卡状态变化均为 0。
- 547 张卡总件数调整，431 张合格数调整，84 张清空旧文件引用。PR-000045 保留 6.73 g，关联 105、106、107。复查 READY=0，PR-000950 保留 121.15 g，原字段未变，仍待历史依据。
- 当晚 JOYE 重编 4,859 单，唯一号 4,859 个，映射差异 0，设计包及生产记录匹配改名均为 0，待重编 0。**这是 12 月 14 日提交后的瞬时结果。12 月 15 日起按第 10 节验收。**

<a id="repair-1215"></a>

## 10. 2026-12-15 历史订单编号恢复实录

批次 `code-restore-20261215-103444`。沿用 v1.0.3，未重新打包、切换应用、刷新缓存或修改 Nginx。按本次授权在线实施，未安排停机。脚本使用 SERIALIZABLE，可能持锁，本次结果不能用于保证以后在线执行无阻塞。

### 10.1 执行过程

- 10:34:44 检查实例、写入与锁状态。10:34:56 开始单事务在线全库备份，10:35:02 导出完成，10:35:07 核验通过。100 张 InnoDB 表的名称和数量逐一匹配，检查了关键表数据段、导出结束标记、gzip 完整性与 SHA256。备份反映一致性快照时点，不能覆盖之后的并发写入。
- [专项 SQL](../../update_deploy_sql/repair-order-codes-before-20261214-2130.sql) 原文件 SHA256 为 `096816eeecb1c253e9ccf01deb7e16ed4f8acba997c37cfbe653892cdaf5ff02`。只加载末行 CALL 之前的定义，保留原始切点，新增两张专项审计表并创建过程。仅对执行会话设置行锁、元数据锁等待上限各 3 秒。
- 10:35:42～10:35:52 PREVIEW，核对清单后于 10:35:58～10:36:09 使用该次令牌 APPLY。回执 APPLIED，4,859 单，4,960 个字段值。10:36:29 订单对比完成，10:36:47 复核审计和备份。四项服务 PID 均未变，预检和提交共 20 次锁采样未发现等待。检查期间 43 条 Nginx 请求无 5xx 或 499，Java 未见 ERROR。公网两端首页、阅片入口 HTTP 200，公共 API 业务码 200。未做登录态业务写入验收。

### 10.2 前后对比与影响范围

共 4,868 单，最后一张旧单创建于 12 月 14 日 21:03:58，第一张新单为 22:12:35。修改前全部为 JOYE，修改后 4,859 张旧单显示原流水号，其中 1,023 张没有设计包。9 张新单的基线字段逐条一致。展示号去重后 4,868 个，主键集合、流水号、状态、版本、删除标志及创建和更新时间未变。

| 变更字段 | 预检及实际修改数 | 与审计目标值不符 |
|---|---:|---:|
| order_main.public_order_code | 4,859 | 0 |
| design_package.package_code | 17 | 0 |
| design_package.file_name | 17 | 0 |
| production_record.design_package_code | 18 | 0 |
| design_package_file.file_path | 16 | 0 |
| design_processing_application.header_snapshot 中的 orderCode | 1 | 0 |
| file_detail.original_filename | 32 | 0 |
| 合计 | 4,960 | 0 |

有效设计包 3,911 个，编号无重复，历史卡关联及加工申请表头差异为 0。已归档申请只调整数据库表头。10,116 条路径记录中 7 个包的 16 条相对路径变更，文件 ID 与存储 URL 不变。37 条含 JOYE 的文件记录中 32 条原名调整、5 条保留，存储名和 URL 哈希不变。234 条命中原号的消息保留原文。未改 COS 对象、原 ZIP、PDF、Excel 或已发送文书。

### 10.3 后续维护与只读复查

以下查询仅用于完成专项修复的库。先核对运行回执，再按当前规则查异常。新增订单会使 JOYE 数量增加，不要固定要求只有 9 张。结果中的重复编号按有效订单统计。

```sql
SELECT state, applied_at AS applied_utc, rolled_back_at AS rolled_back_utc
FROM ygb_code_20261214_run WHERE id=1;

SELECT COUNT(*) AS orders_total,
       SUM(create_time IS NULL) AS missing_time,
       SUM(create_time < '2026-12-14 21:30:00'
           AND NOT (BINARY public_order_code <=> BINARY order_code)) AS old_mismatch,
       SUM(create_time >= '2026-12-14 21:30:00'
           AND (public_order_code IS NULL OR NOT REGEXP_LIKE(public_order_code,
                '^JOYE[0-9]{2}(0[1-9]|1[0-2])[A-HJKMNP-Z][2-9]{6}$','c'))) AS new_format_error
FROM order_main;

SELECT COUNT(*) - COUNT(DISTINCT public_order_code) AS duplicate_or_empty
FROM order_main WHERE is_deleted=0;

SELECT field_name,COUNT(*) AS changed_fields
FROM ygb_code_20261214_backup GROUP BY field_name ORDER BY field_name;
```

预期状态 APPLIED，缺失时间、两类编号异常和重复或空值计数均为 0。格式查询不验证校验字母。审计表为当次变更记录，不随日常业务变化。

- 按订单 ID 追溯。`joye_local_order_code_map_v1.old_code` 是此前的 12 位虚拟号，`new_code` 是 12 月 14 日发出的 JOYE。12 月 15 日恢复目标为 `order_main.order_code`。旧 JOYE 可能复用，不保证可用它单独定位历史订单。
- 保留原映射、专项审计和两次备份。不要再用第 6.2 节的全量重编过程检查当前系统，也不要要求历史映射的 new_code 等于现展示号。整份专项 SQL 末行会直接 APPLY，不能用于日常检查。
- 若需撤销，先查回执及备份后新增写入。自动回滚要求原令牌和数据指纹匹配，新增或修改订单后可能被拒绝。先另做最新备份，按[专项说明](../../update_deploy_sql/repair-order-codes-before-20261214-2130.md)评估差异，禁止用任一旧库直接覆盖现库。

<a id="evidence"></a>

## 11. 备份索引和未完成验收

在受控备份根目录 `/home/app/yigongbao-native/backups/` 下按批次查找。两个目录中各自的 `before.sql.gz` 不可互换。两次都核验了备份文件，未对当次归档另做试恢复。

| 批次 | 文件大小（字节） | before.sql.gz 的 SHA256 | 主要凭证 |
|---|---:|---|---|
| ygb-v103-20261214-204141 | 36,108,484 | `761c6210649c27516205817f05897e69791bf5e22d1de4c54b531d4c02827e2a` | paths.txt、baseline.log、rollback.sha256、A.status.tsv、B.status.tsv、merge-*.tsv、joye-*.tsv、regenerate.tsv |
| code-restore-20261215-103444 | 36,322,919 | `ff60bb860caeb9361cec647c312dada568855415b4cd2a3bf23e7ba9457bf220` | backup.sha256、before/after 各组 TSV、PREVIEW.tsv、APPLY.tsv、verification.tsv、evidence.sha256 |

原始回执包含令牌，明细可能含业务数据，限授权人员查看，禁止上传 GitHub。

- 按 regenerate.tsv 跟踪 84 张流转卡的重新生成及核验。PR-000950 等待历史拆分依据。
- 7 个包的数据库目录名和原 ZIP 内部路径可能不同，尚未逐包下载重解析。真实账号下单、审批、三个角色的菜单、完整影像加载和设备业务闭环仍需业务验收。
- 大屏匿名访问风险见本文开头。GitHub 构建只打包后端，不部署、不执行数据库变更。用 Actions 中的手动构建选择 v1.0.3 标签，按任务摘要核对提交与 JAR 摘要。
