# 当前生产增量 SQL

> **v1.0.3 维护提示**　12 月 15 日已完成[历史编号分界修复](repair-order-codes-before-20261214-2130.md)。禁止对现网再次全量重编 JOYE。专项脚本末行会直接提交，不能加入常规增量。详见[生产执行记录和现行验收](../deploy/native/RELEASE_v1.0.3.md#repair-1215)。

现有实例先对照目标库的变更记录、表结构和配置值，再选择尚需执行的编号。2026-11-29 版本的 01 至 08 有单独的[生产执行记录](../deploy/native/PRODUCTION_DEPLOYMENT_RECORD_2026-11-29.md)。低于该基线的实例需先核对对应历史升级步骤。

| 编号 | 用途 | 发布时核对 |
|---|---|---|
| [09](09_2026-12-01-production-product-model.sql) | 成品与打印模型的关联表 | 检查表、主键和唯一键。历史重量或产品数据修复是独立操作。 |
| [10](10_2026-12-02-order-print-cancellation.sql) | 扩容修改申请差异字段 | 核对 `order_modification_apply.modification_diff` 为 MEDIUMTEXT 或 LONGTEXT。 |
| [11](11_2026-12-02-merge-order-display-columns.sql) | 合并订单、设计、生产、质检和仓储的默认列及用户列 | 先部署支持旧配置归一化的新应用，确保写入配置的旧版本全部退出。使用[只读核查](../sql/check-order-public-code-column-settings.sql)记录变更前后的配置并保存受影响原值。复查原表头、每页订单号列数和虚拟号检索结果。 |
| [12](12_2026-12-02-drawing-viewer-base-url.sql) | 修正图纸阅片器的旧默认地址 | 只更新启用、未删除并精确匹配旧默认值的配置。核对目标环境的实际公开阅片入口；分别从有、无 PC 上传二维码的新图纸用手机扫码，验证仅有数据包模型的订单能打开预期模型。 |
| [13](13_2026-12-02-file-order-lookup-indexes.sql) | 文件查订单的反查索引 | 检查 `design_package_file.file_id` 和 `production_record.flow_card_file_url` 是否各有可用的首列索引。按目标数据量安排建索引窗口。 |
| [14](14_2026-12-03-joye-public-order-code.sql) | JOYE 展示号扩容与唯一索引 | 在新版订单服务启动前执行。保留已发旧号，15 位新号在软删除后也保留唯一性。 |
| [15](15_2026-12-03-production-list-column-widths.sql) | 加宽生产、质检和仓储列表列宽 | 同步系统默认和已保存的用户列宽。历史实例先执行 11 合并订单号列，再执行 15。 |
| [16](16_2026-12-03-production-order-label-quality-hospital-width.sql) | 生产列表表头改为“订单编号”，质检医院列加宽至 260 px | 同步系统和个人列配置，保留自定义表头和更大的列宽。 |
| [17](17_2026-12-08-rebuild-body-part-category.sql) | 初始化部位允许的重建项目分类 | 执行过旧版 17 的库也须执行本版一次。首次执行会为所有未删除部位补齐字典 13 的全部启用类型，包括此前未勾选的类型。完成记录与回填在同一事务提交，之后重跑保留管理员的勾选和清空操作。 |
| [18](18_2026-12-09-design-screen.sql) | 设计信息大屏新表、字典 `10.23`、参数配置及「模块管理 → 设计大屏管理」菜单授权 | 仅新建 3 张 `design_screen_*` 表并追加配置与菜单，不改动已有业务表结构；发布后核对 `/dashboard/design-screen/overview` 免登录访问及「模块管理 → 设计大屏管理」菜单可见性。 |

生产增量使用 `upload-release-sql.ps1 -Mode upgrade -Numbers <本批编号数组> -Target <目标>` 准备所选文件及 SHA256，依照[发布手册](../deploy/native/RELEASE_RUNBOOK.md)区分上传、核对和执行。无编号维修脚本须按其具体用途单独处理。

空白演练库由 `-Mode init` 从 [ddl.sql](../sql/ddl.sql) 和 [init.sql](../sql/init.sql) 初始化。此模式的 00、01 是结构和种子的传输顺序，与生产增量编号分开。生产恢复点存放在受限制的归档目录，并遵循[恢复流程](../deploy/native/PRODUCTION_CUTOVER.md)。
