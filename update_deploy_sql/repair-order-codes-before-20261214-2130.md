# 2026-12-14 正式订单编号分界修复

[一次性 SQL](repair-order-codes-before-20261214-2130.sql) 适用于已执行 14 号结构升级和全量 JOYE 重编的 MySQL 8 实例。独立执行一次，切勿加入每次发布的增量清单。执行后停用已有的全量重编任务和脚本入口，避免把旧单重新编号。

## 执行范围

以正式订单的北京时间 `order_main.create_time` 为准，字段类型为 DATETIME。上线前先用已知的边界订单核实库内时间确实按北京时间存储。切点不做时区换算。

| 范围 | 结果 |
| --- | --- |
| 早于 2026-12-14 21:30:00，含软删除 | `public_order_code` 取同一行 14 位 `order_code`。具备这些订单访问权限的用户都能看到并搜索原号。 |
| 恰好在切点或更晚正式落单，含此前创建的草稿 | 沿用已发 JOYE。后续发号使用当前应用规则。 |
| 旧订单在切点之后产生的业务 | 通过主单 ID 关联，按所属订单恢复编号。包号保留原序号字符串和前导零。 |
| 业务副本 | 涵盖设计包、包内模型名及相对路径、设计产品及关联模型、加工申请表头的 orderCode 和明细、生产记录、生产产品和模型、明确归属的文件原名。仅替换本单当前 JOYE 完整标记。 |
| 其他数据 | 独立历史专区、物理对象键、URL、二维码目标、旧文件字节、独立备份快照及审计原文保留。消息卡订单号由应用实时取值。旧文书或已保存的分享图再次打开时可能仍含 JOYE。 |

**曾发 JOYE 号的复用风险**　旧单的 JOYE 撤下后，当前发号器依赖主表唯一索引，同一发号月份内有机会重新发出该号。对切换期间已发出的单据，用本次备份表配合订单 ID 和时间核对。若业务要求这批 JOYE 永久禁止再发，在完成发号保留机制前应暂停本次变更。

## 一次执行

**运行整份脚本会直接提交变更。** 已经运行过旧版预检的库也可直接运行新版完整文件。脚本会更新存储过程并复用已有审计表。仅运行文件末行会调用库中已有的旧过程。

1. 创建并核实整库可恢复备份。停掉所有写入来源，含多实例、异步任务、导入、备份恢复和同步。核实没有待提交的订单事务。保持停写直至验收或撤销。
2. 在目标主库用全新的 mysql 客户端连接，指定业务库和 `--default-character-set=utf8mb4`，关闭遇错继续。使用有相关表查询、更新、建表、临时表、例程创建与执行、索引及触发器查看权限的维护账户。要求严格模式、autocommit=1、SQL_SAFE_UPDATES=0。使用支持 DELIMITER 的脚本模式。
3. 在仓库根目录启动客户端时，执行下列命令。异地执行时替换为客户端本机脚本路径。

```sql
SOURCE update_deploy_sql/repair-order-codes-before-20261214-2130.sql
```

脚本先创建审计表并重建专用存储过程，这部分 DDL 单独提交。随后自动执行校验、逐字段备份、业务更新和写后复核。校验通过后，备份、业务变更与执行回执在同一事务提交。

查看最后一个结果集。**APPLIED** 表示本次已提交，请保存 `rollback_sql`、`orders_changed` 和 `field_changes`。**ALREADY_APPLIED** 表示此前已经提交，本次跳过写入。

核对输出的实例 UUID、库名、切点两侧单量、相邻时间、软删除数及逐字段变更数。主表变更数应等于切点前全部正式订单数。`unlinked_joye_file_names_skipped`、`review_titles` 和 `review_remarks` 非零时，核对未关联文件或消息原文。结构化订单号由应用读取主表时更新展示。

## 提交后核验

在停写窗口执行以下只读检查。前三个计数均应为 0，回执应为 APPLIED。过程内还会重新读取相关字段并比对目标指纹，校验切点起所有订单的编号和原有更新时间。

```sql
SELECT COUNT(*) AS wrong_before
FROM order_main WHERE create_time < '2026-12-14 21:30:00'
  AND NOT (BINARY public_order_code <=> BINARY order_code);

SELECT COUNT(*) AS wrong_from_cutoff
FROM order_main WHERE create_time >= '2026-12-14 21:30:00'
  AND NOT REGEXP_LIKE(public_order_code,'^JOYE[0-9]{4}[A-HJKMNP-Z][2-9]{6}$','c');

SELECT COUNT(*) AS wrong_related_prefix
FROM (
    SELECT order_id, CONVERT(package_code USING utf8mb4) COLLATE utf8mb4_bin AS code FROM design_package
    UNION ALL
    SELECT order_id, CONVERT(design_package_code USING utf8mb4) COLLATE utf8mb4_bin FROM production_record
) x JOIN order_main o ON o.id=x.order_id
WHERE o.create_time < '2026-12-14 21:30:00'
  AND NOT (BINARY SUBSTRING_INDEX(x.code,'-',1) <=> BINARY o.order_code);

SELECT state,applied_at,rolled_back_at,applied_by FROM ygb_code_20261214_run WHERE id=1;
```

抽查新旧订单的查询、订单详情、普通及自定义导出、设计包下载名、加工申请打开、生产卡包号和扫码阅片。使用只读方式验收，避免生成新文件或触发写入。旧订单下一次上传需使用恢复后的原号作为文件名前缀。待写入恢复后再测试上传和新单创建。

## 失败及回滚

- SQL 异常会回滚未提交的事务。客户端断线或回执丢失时，重新连接原主库查询运行表。状态为 APPLIED 则已提交，重复调用只返回 ALREADY_APPLIED。空表表示尚无已提交的本次修复，先确认先前连接已经退出。
- 在停写窗口内如需撤销，执行 APPLIED 输出的 **rollback_sql**。若回执丢失，可通过下列查询取回命令。核对后单独执行。返回 ROLLED_BACK 后保留备份和回执，过程会拒绝再次应用。
- 出现数据漂移或备份核验失败，自动回滚会被拒绝。恢复写入后需按完整备份和增量变更独立评估恢复，避免覆盖新业务。
- 限制审计表访问权限。`ygb_code_20261214_backup` 中 `field_name='order_main.public_order_code'` 的记录保存本次的订单 ID、变更前 JOYE 和恢复后的原号。更早的 `joye_local_order_code_map_v1.old_code` 是另一轮迁移之前的虚拟号。

```sql
SELECT CONCAT('CALL ygb_cutover_20261214(''ROLLBACK'',''',token,''');') AS rollback_sql
FROM ygb_code_20261214_run WHERE id=1 AND state='APPLIED';
```
