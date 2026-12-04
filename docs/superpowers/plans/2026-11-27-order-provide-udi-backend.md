# 提单“提供UDI码”后端实施计划

**交付目标**　在现有订单接口上保存提单人的勾选选择，让正式订单的分页和详情始终返回一致的 `provideUdi`。前端随后可据此显示 UDI 标签。本阶段的验收可独立通过 HTTP 和数据库完成。

**依据与范围**　按 2026-11-26 的提单需求和 2026-11-27 的后端优先要求设计。技术栈沿用 Java 21、Spring、MyBatis-Plus、MySQL 和 Maven。实际产品码由生产模块按产品记录管理。此次范围为订单业务库、订单接口和自动化测试。

## 一、确定字段契约

| 场景 | 最终订单类型 | 输入 provideUdi | 持久化结果 |
|---|---|---|---|
| 新建订单或草稿 | 医疗器械（1） | 省略或 null / 0 / 1 | 分别为 0 / 0 / 1 |
| 编辑草稿或订单 | 医疗器械（1） | 省略或 null | 保留已有值 |
| 使用草稿 ID 提交 | 医疗器械（1） | 省略或 null | 继承该草稿的值 |
| 编辑或从草稿提交 | 医疗器械（1） | 显式 0 或 1 | 使用本次选择，0 可取消原先的 1 |
| 所有写入入口 | 非医疗器械（2） | 省略、0 或 1 | 一律为 0 |
| 所有写入入口 | 任意 | 整数超出 0～1 | 返回现有参数错误，写入失败 |

建议允许在已有的订单修改权限、阶段和审批规则内调整该标记。局部修改先确定最终订单类型，再计算标记。沿用原有订单类型合法性和机构资质校验。响应使用 JSON 数字 0 或 1，字段名固定为 `provideUdi`。历史单的 0 表示没有提单勾选记录。

## 二、数据库和迁移

- [ ] 在 `sql/ddl.sql`、`sql/ddl-prod.sql` 的 `order_draft` 和 `order_main` 增加同一列。同步 `yigongbao-parent/yigongbao-module-order/src/test/resources/schema.sql` 中的两张测试表。
- [ ] 在 `yigongbao-parent/sql/migration/2026-11-27-order-provide-udi.sql` 编写增量脚本。按现有发布目录惯例将同一脚本纳入 `update_deploy_sql` 下一可用序号，更新执行清单。每张表独立检查列是否存在及定义是否匹配，允许首张表成功后重跑。

```sql
-- 以下是迁移的目标结构。发布脚本应逐表判定后再执行。
ALTER TABLE order_draft ADD COLUMN provide_udi TINYINT NOT NULL DEFAULT 0 COMMENT '提供UDI码（0否，1是）';
ALTER TABLE order_main  ADD COLUMN provide_udi TINYINT NOT NULL DEFAULT 0 COMMENT '提供UDI码（0否，1是）';
```

- [ ] 在含历史单的 MySQL 测试库验证首次执行、重复执行、仅一表已加列三种情况。核对两列类型、默认值和空值约束，抽查迁移前记录均读为 0。此需求仅追加标记，迁移无需业务数据回填或索引。

## 三、实现写入

以下类位于 `yigongbao-parent/yigongbao-module-order`，正式订单实体 `OrderMainEntity` 位于 `yigongbao-common`。

- [ ] 在 `OrderMainEntity`、`OrderDraftEntity` 添加 `Integer provideUdi`。在 `CreateOrderDTO`、`CreateOrderDraftDTO`、`OrderModifyFullDTO` 和既有更新服务的 `UpdateOrderDTO` 中加入同名可选字段、取值说明和 0/1 校验。入参保留 null，方便识别旧调用方的请求。
- [ ] 将上表的计算规则集中到订单模块，例如在 `OrderDataValidator` 增加 `resolveProvideUdi(Integer effectiveOrderType, Integer requested, Integer previous)`。新建时 previous 为空，编辑时来自数据库。从草稿建单时来自已验证归属的草稿。
- [ ] 在 `OrderDraftServiceImpl.saveDraft` 的显式业务字段赋值处计算并保存标记。编辑场景先取已存值；继续执行原有归属、过期及已提交状态检查。
- [ ] 在 `OrderMainServiceImpl.createOrder` 分别处理直提和带草稿 ID 的提单。当前代码锁定草稿后从请求 DTO 复制到订单。带 ID 且请求缺字段时，应在原事务内、成功锁定本人草稿后读取其标记。最终以本次提交的有效订单类型计算，再写入正式订单。保留原有并发防重和失败回滚。
- [ ] 在已有 `createFromDraft` 服务路径复用同一规则。在 `updateOrder` 中防止通用属性复制将缺省字段覆盖为空。只提交版本号的 `resubmit` 沿用原数据。

## 四、处理直接修改和审批

- [ ] `OrderModifyFullServiceImpl` 有独立的缺失字段合并、变更识别和分组写入逻辑。在合并后计算有效标记，加入 `ORDER_INFO` 变更识别、旧新值摘要和落库分支。仅调整勾选值也必须形成一条有效修改。
- [ ] `OrderModifyApplyServiceImpl.submitApply` 使用 `OrderDiffCalculator` 生成审批预览，再把请求内容和差异分别保存为 JSON。预览比较有效新旧值，字段展示名为“提供UDI码”，值展示“是/否”。审批指令保留“未提供”与“显式取消”的语义，避免缺字段的历史申请在审批时覆盖正式订单。
- [ ] 审批通过走既有完整修改服务，重新根据实际订单和申请计算有效值；待审、驳回和过期均保持原单标记。复用现有权限、修改窗口和冲突处理。申请表沿用现有 JSON 列。

## 五、返回列表和详情

- [ ] `OrderListVO` 和 `OrderDetailVO` 增加 `Integer provideUdi`。`OrderQueryHelper.toOrderListVO` 是手动映射，需显式赋值。详情由 `OrderMainServiceImpl.toOrderDetailVO` 同名复制，用响应断言验证。
- [ ] `OrderDraftDetailVO` 和 `OrderDraftServiceImpl` 草稿详情转换同步赋值，支持重新打开继续编辑。正式订单列表提供该字段即可显示标签，不需要增加后端可配置列。草稿列表展示标签、导出、搜索、产品赋码和质检规则不在本次验收范围内。
- [ ] 在现有 DTO/VO 的接口说明中注明缺省语义及读写值。联调使用现有 Controller 路径，相对应用上下文的入口如下。

| 方法和路径 | 验证内容 |
|---|---|
| POST /order/draft；GET /order/draft/{id} | 保存、更新、回显草稿 |
| POST /order | 直接创建，或传草稿 id 提交 |
| POST /order/page；GET /order/{id} | 分页记录和详情都返回数值 provideUdi |
| PUT /order/modify/{orderId}/full-v2 | 按角色和状态走已有修改分支 |
| POST /order/modify/{orderId}/apply；PUT /order/modify/apply/{applyId}/audit | 申请、审批及正式订单生效时点 |

## 六、测试与发布

按下表先写失败用例，再实现对应改动并运行相关测试。对与版本兼容、审批时点有关的用例，要断言持久化结果或重新查询的接口响应。

| 测试组 | 用例与预期 |
|---|---|
| 参数和创建 | 医疗器械直提传 1、0、缺省分别存 1、0、0；非医疗传 1 存 0；传 -1、2 请求失败。 |
| 草稿 | 医疗草稿存 1 后回读为 1；旧客户端更新其他字段仍为 1；显式传 0 后回读为 0；从医疗改为非医疗自动清零，再切回医疗仍是 0。 |
| 草稿提交 | 已勾选草稿带 ID 提交但省略字段得到 1；显式传 0 得到 0；最终订单类型改为非医疗得到 0。重复提交只生成一单，建单失败后草稿仍可重试。另测 createFromDraft 的同名复制路径。 |
| 查询 | 扩展 OrderQueryHelperTest、订单分页服务和接口测试。对同一笔单断言数据库、分页记录及详情三处取值一致，包括 1、0、迁移前历史订单。 |
| 修改 | 扩展 OrderModifyFullServiceImplBoundaryTest。只改 UDI 有变更记录；省略字段改其他信息能保留原值；订单类型和标记同时修改时以最终类型为准。 |
| 审批和兼容 | 扩展 OrderDiffCalculatorTest、OrderModifyApplyServiceImplBoundaryTest。检查预览“是→否”、待审原值、批准后生效、驳回后保持；审批旧 JSON 或只传版本号重新提交后，已有标记仍正确。 |

在仓库根目录用 JDK 21 执行模块及其依赖回归：

```powershell
mvn -f yigongbao-parent/pom.xml -pl yigongbao-module-order -am test
```

- [ ] 检查 Maven 汇总以及新用例确实执行。再在迁移后的 MySQL 测试库用测试账号完成“草稿存 1 → 旧格式请求提交 → 分页和详情均为 1 → 合规修改为 0 → 两接口均为 0”。
- [ ] 发布顺序为测试库演练、目标库增量迁移、检查两表结构、部署后端、以旧格式和新格式请求冒烟。数据库就绪后再启动包含新实体映射的实例。
- [ ] 如需应用回退，保留新增列及已有勾选数据，先回退应用。恢复新版本时核验回退期间修改过订单类型的记录，重点检查非医疗器械订单的标记。
