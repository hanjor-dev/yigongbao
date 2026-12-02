# 设计阶段申请取消本地打印实施计划

**目标**　在现有「修改订单 → 提交申请 → 审批」内，支持将本地实体交付改为仅设计服务。生产首次认领与提交申请互斥。设计完成但生产尚未接单的订单也能办理。

**适用范围**　本计划按交付方式实施，医疗器械、非医疗器械均独立验收。设计阶段显式 1→0 共用同一申请和审批规则，订单类型变更仍独立校验。

**技术路径**　Spring 事务、MyBatis-Plus、MySQL、PC/H5 Vue。沿用订单全量修改 DTO、申请表、审批接口和日志；生产模块负责检查和撤销生产任务。审批差异继续使用现有列，增量脚本 10 将其扩为 MEDIUMTEXT，以容纳多卡订单的两份快照。

**本地实施验收（2026-12-02）**　后端针对申请、设计和生产的 333 项回归全部通过，含 10 项隔离 MySQL 集成测试。PC、H5 构建和模拟 API 浏览器验收通过。增量脚本 10 已在隔离库执行及重跑，实测 400 张卡的两份快照合计 82,474 字节。发布前及上线后核验由目标环境执行。

## 已确定的业务口径

| 时点 | 业务行为 |
|---|---|
| 申请资格 | 原始主单交付值严格等于 1、申请的新值等于 0，且阶段为 20、状态为待设计 2010、设计中 2020 或设计完成 2030。显式排除已取消、已完单。对历史空值、1→2、0→1、其他普通修改沿用各自原规则。 |
| 提交 | 查整单原始包及历次追加批次的卡。零卡或全部未认领且无作业记录才受理。任一卡已认领或出现实际作业，拒绝提交并返回授权范围内的卡号和原因。提交成功仅登记申请，卡和主单仍是原状态。 |
| 待审 | 整单暂停首次认领，覆盖待审期间新生成的卡。设计师仍可进行正常设计。生产端列表、详情、旧页面、直接下载接口均遵守该规则。普通修改申请不触发暂停。 |
| 审核通过 | 锁内复核最新资格，将核准的待认领卡、待生产件和未开始工序一并逻辑删除（`is_deleted=1`），在审批记录中保存实际影响，主单交付改为 0。主单保留当前阶段、状态、原设计完成时间。原来为 2030 的订单可以走现有手动完成到 8010；2010/2020 继续完成设计。 |
| 驳回或过期 | 自动恢复首次认领资格，卡件不需要恢复状态。到期以实际时间为准，清理定时任务即使尚未执行，也不能延长暂停。当前申请状态枚举只有待审、通过、驳回、过期，本期不增设撤回流程。 |
| 存量数据 | 卡、件、工序保留原业务状态，逻辑删除后从生产列表、详情、台账、导出和统计中排除。审批记录保存卡号和处理数量，设计文件及历史文书继续按原权限查阅。医疗器械分类、UDI 选项等遵循各自原修改规则，取消本地打印本身不改这些字段。 |

## 代码位置及职责

以下 Java 文件以各模块的 `src/main/java/com/yigongbao/` 为源码根。测试在同一模块的 `src/test/java`。PC、H5 是相邻的独立仓库。

| 模块 | 主要文件 | 职责 |
|---|---|---|
| order | `OrderModifyApplyServiceImpl.java`、`OrderModifyFullServiceImpl.java`、`OrderProductionRouteGuard.java`、`OrderModificationApplyMapper.java`、`OrderModificationDiff.java`、`OrderDiffCalculator.java` | 申请资格、差异、有效待审查询、审批回写和旧路径隔离 |
| production | `ProductionRecordServiceImpl.java`、`ProductionRecordMapper.java`、`ProductionProductMapper.java`、`ProductionProcessMapper.java`、`ProductionProductModelMapper.java`、`ProductionProcessServiceImpl.java`、`DesignCompletedListener.java` | 全批次核查、首次下载认领、按核准范围逻辑删除任务、过滤已删除记录 |
| design / flow | `ProcessingApplicationMapper.java`、`ProcessingApplicationServiceImpl.java`、`DesignFileServiceImpl.java`、`DesignWorkorderServiceImpl.java`、`FlowOrderMapper.java` | 历史资料可见性、包是否已投产、当前批次及有效卡聚合 |
| PC | `src/views/business/orderComponents/{orderCreateDialog,modifyApplyDetailDialog,orderDetailDialog}.vue`、`src/views/business/manufacture.vue` 及其明细组件、`src/api/order.ts` | 复用修改表单、显示审核影响、生产待审提示及原有完单 |
| H5 | `src/views/order/{create,applyDetail,detail}.vue`、`src/api/order.ts` | 申请、审批、完单请求及版本参数 |

## 实施步骤

### 接口与存储约定

| 位置 | 实现约定 |
|---|---|
| `OrderModificationDiff.printCancellation` | 服务端专用可选对象，含 `submitted` 和批准成功才写入的 `executed`。摘要中 `cards` 按 ID 排序，元素含 `id`、`recordNo`、`packageId`，另记 `pieceCount`、`processCount`。`executed` 加上 `protectedPackageIds`，包括批准时已有生产资料的有效设计包（即使尚无卡）。它是历史包只读保护的依据。对外新增 ID 字段用十进制字符串无损传输。普通申请和旧 JSON 缺此对象时按原格式读取。 |
| `ApplyDetailVO` / `AuditApplyDTO` | `GET /order/modify/apply/{applyId}` 对有效待审转换另返 `currentPrintCancellation`，含实时摘要及可选阻塞原因。`PUT /order/modify/apply/{applyId}/audit` 在批准此类申请时新增 `confirmedRecordIds`；必须与锁内卡 ID 集合完全一致。空数组表示确认零卡，缺字段表示客户端未确认。驳回和普通审批继续接受原请求。审批结果参数 `1=通过、2=驳回`，申请表状态另用 `ApplyStatusEnum` 的 `1/2/3/4`。 |
| `ProductionRecordVO` / PC 生产 API | 授权可见的待认领卡在列表和详情增加 `claimPausedByPrintCancellation` 布尔值；列表按本页订单批量取值。定位到 `productionDetailDrawer.vue` 和 `src/api/production.ts` 的下载入口。认领失败返回业务原因，接口以卡 ID 定位。 |
| 生产模块的事务边界 | `OrderPrintCancellationService` 接口位于 order，production 的实现仅用 Mapper 读取/写入，参与外层事务，避免反向依赖或注入订单审批服务形成 Spring 循环。新接口进入构造器后，同步更新显式 `new` 的测试及测试配置 Bean。 |

### 1. 建立统一的方向识别、生产核查和申请数据约定

- [ ] 在 order 模块以锁定后读出的主单旧值和 DTO 新值识别明确的 1→0。DTO 缺字段、原值为空、普通申请携带未变化的全量交付字段，都不触发。仅为该方向增加有审批上下文的例外，保留 `OrderProductionRouteGuard` 对其他路线及订单类型的保护。组合变更中逐项核验，不能以交付例外放行原本禁止的改型。
- [ ] 建议在 order 模块定义生产核查接口 `OrderPrintCancellationService`，由 production 模块实现。`inspect(orderId)` 返回待撤卡的 ID/编号、件数、工序数、首个阻塞卡号和原因；`softDeleteUnclaimed(orderId, applyId)` 在调用方事务中再次核查，执行并返回逻辑删除前取得的卡号及各表实际处理数量。order 不引入 production 的 Mapper 或反向模块依赖。
- [ ] 核查按整单所有批次进行。活动卡须为 2030，且无认领人、认领中心、打印开始或子记录作业事实。待生产件和未开始工序可以随卡逻辑删除；任一已执行工序、质检或出入库记录优先作为阻塞证据。原整单取消流程留下的已取消卡不纳入本次删除范围，若仍能查到它曾被认领或作业的事实，也不能凭“已取消”放行；历史矛盾数据提示人工核实。
- [ ] 新增 `ProductionProcessTransferMapper` 检查有效流转事实，即使卡状态仍为 2030 也阻止提交。生产件和工序均要求 `status='pending'`，并检查认领归属、打印/工序起止、质检、入出库时间及人员等实际作业证据。建卡时就可能生成卡号、生产批号、件号、二维码和工序模板，这些预生成值本身不代表已认领。阻塞时先返回确定的首张卡（按 ID 排序），避免在 PC/H5 泄露其他订单信息。
- [ ] 在现有 `modification_diff` JSON 增加服务端生成的可选 `printCancellation` 段，存申请时摘要、审批实际撤销卡 ID/编号和数量。审批详情区分提交时、当前待审批及已执行结果。保留原 `apply_type` 和 `infoFields`。首选复用现有字段，并按真实多卡规模检查 TEXT 容量和列表查询成本。
- [ ] 明确拆开两个调用点：`submitApply` 中的 `productionRouteGuard.check` 及 `OrderModifyFullServiceImpl` 中先后执行的 `validatePhysicalDeliveryChange`、`productionRouteGuard.check`。只在新提交/已复核的转换上下文跳过交付方向拦截；若同时改订单类型，删除卡件前对原单执行原类型校验（可调用 `check(order, requestedType, null)`）。上下文仅由服务端持锁核验申请 ID、订单 ID、原值和服务端标记后生成；单有 `skipPermissionCheck=true`、客户端自报标记或默认表单值均不足以放行。测试覆盖全量 payload 未改交付、普通审批、非法组合改型与管理员直改。

### 2. 让提交申请和首次认领互斥

- [ ] 从 `submitApply` 既有主单锁内执行范围、设计状态、重复待办及生产核查；任一卡阻塞时返回如“流转卡 XXX 已被认领，无法申请改为仅设计服务”。成功提交申请后才产生暂停效果，提交失败不能改变生产、通知或主单状态。
- [ ] 在申请 Mapper 增加按订单查询有效待审转换的能力。仅匹配未删除、`PENDING`、`expire_time > 当前时间`、申请阶段有效以及服务端标记的 1→0。实现上先按订单与状态缩小范围再读标记；列表批量查询，避免对每张卡单独查一次。不要直接把 `hasPendingApply` 用作生产暂停条件。
- [ ] 改造 `ProductionRecordServiceImpl.downloadDataPackage` 的首次认领分支。现有路径先锁卡。调整为先定位订单 ID，再锁主单并当前读目标卡、核对归属、权限、卡状态及待审申请，最后条件认领。提交、审批、首次认领及设计完成建卡采用兼容的锁顺序；涉及多卡时按卡 ID 升序。定位 ID 的普通查询不能替代锁后的当前读，尤其在 MySQL REPEATABLE READ 下。
- [ ] 写路径固定顺序：定位父单 ID → `order_main FOR UPDATE` → 当前读待审申请行 → 按 ID 升序锁该订单相关卡及子行。`submitApply`、首次认领和审批在 RR 下用锁定读获取决策数据，避免普通快照遗漏刚提交的申请/卡；审批首次普通读只取定位信息。锁内读取主单失败即终止该转换，不回退到无锁 `selectById`。列表展示可用普通读，禁止拿列表缓存做放行依据。
- [ ] 有效暂停以 `order_id`、`is_deleted=0`、`status=1`、`expire_time > now`、`apply_phase=当前阶段=20` 和服务端写入的非空对象 `printCancellation.submitted` 同时判定。单单据先按订单索引取候选，再读标记；手写 JSON SQL 时处理 TEXT 中的空值和旧格式。认领后端先验数据范围，再返回暂停原因；成功分支再更新认领人、中心及通知。
- [ ] 两个真实事务做双向交错测试：提交先获得订单锁，则认领失败；认领先提交，则申请失败。另验零卡申请后设计完成并建卡，新卡也暂停。不要依赖 sleep 碰撞，两连接用同步点控制交错顺序。

### 3. 审批、生产任务逻辑删除、到期和失败回滚

- [ ] `auditApply` 锁主单后再锁申请，按锁后时刻复核状态及到期时间。`claimAuditApply` 的条件更新也带上仍待审和未到期条件；通过时在当前已锁申请实体上合并 `executed`，避免方法末尾的 `updateById(apply)` 用旧 JSON 覆盖结果。重复批准、驳回、普通审批沿用原权限和幂等保护。旧的无标记 1→0 申请允许按原流程驳回；批准时提示重新提交。
- [ ] 给审批详情返回当前影响范围。审核人打开页面后如新增待撤卡，服务端将批准请求携带的已确认卡范围与锁内结果对照，提示刷新后再确认，防止静默扩大撤销范围。只有当前请求属于本次转换时才要求此项；零卡用明确的空集合表示。
- [ ] 锁内固定核准的卡 ID，先读取卡号及关联件、工序数量。仅对这些卡下有效的待生产件（`production_product`）、未开始工序（`production_process`）及待认领卡（`production_record`）执行逻辑删除。按主键、原状态及 `is_deleted=0` 条件更新为 `is_deleted=1`，核对各表行数；发现已认领、工序流转记录或其他实际作业事实则终止整笔申请。保留原业务状态与业务编号，整单取消监听器沿用原用途。
- [ ] 在一个事务中完成审批状态条件更新、主单交付及版本更新、卡件及工序逻辑删除、实际影响摘要和关联申请 ID 的修改日志。任一步失败全量回滚；双击审批、应用重试均不能重复删除或重复记账。审批仅做整单通过或驳回，不能只执行同一申请中的其他字段。
- [ ] 批准写入顺序使用同一事务：锁后取申请和当前影响 → 校验标记、权限、组合改型及已确认卡集合 → 条件抢占本申请 → 带可信申请上下文执行既有全量修改与卡件删除 → 将实际摘要写回同一申请实体并更新审核人/时间。普通重载默认不开例外，生产删除服务不要求申请在同一事务内抢占后仍为 PENDING。版本递增以锁内最新值为准；现有 `getVersion()+1` 对历史 NULL 会报错，按完成设计的兼容口径将 NULL 视为 0。覆盖待审中发生 2020→2030 的版本递增、重复审批及中途故障。
- [ ] 所有入口把 `expire_time IS NULL`、到期时间小于等于当前时间或已跨申请阶段视为失效。`submitApply` 现直接查询所有 PENDING：改为在主单锁内先复用 `expireApplicationsForOrder` 清理，再以当前读检查重复申请；过期后可立即再申请或认领。`auditApply` 现有“写过期再抛异常”会受事务回滚影响，认领、重复申请及详情均按有效期判定，不能依赖这次写入成功；展示/定时清理与相同边界对齐。测试恰好到期、定时器未跑、等待主单锁时跨过到期点。

### 4. 处理设计资料、列表与统计

- [ ] 检查 `ProcessingApplicationMapper.packageIssued`、设计包关联查询、`DesignWorkorderServiceImpl.handoffPackages`、生产当前批次和数量汇总。所有生产业务列表（含历史列表）、详情、按卡号查询、台账、导出和统计仅返回有效卡件工序；检查手写 SQL 和直接按子记录 ID 访问的入口。`production_product_model` 无删除标记，保留关联记录；按有效生产件过滤，避免模型仍出现在生产查询中。历史发卡事实使用审批快照追溯，回归验证原设计包权限、设计完成事件重放与 0→1 保护。
- [ ] 按 `executed.protectedPackageIds` 和所属订单识别历史生产资料；与原包 ID/文档版本绑定，避免将其他原生仅设计/异地打印订单也冻结。为只读展示查询已有指令单、图纸与加工申请版本，校验订单访问权、原文档权限以及包/文档归属。`DesignDocServiceImpl` 的部分下载和预览会调用 `ensureInstruction/ensureDrawing` 生成文件，历史读取应直接取已有版本，缺失时显示“无历史文件”。`ProcessingApplicationServiceImpl.history/download` 区分历史读取与草稿新鲜度校验；保留现有下载授权，不在历史读取中生成、确认或重新归档。
- [ ] 在 `DesignPrintInfoServiceImpl`、`DesignDocServiceImpl`、`ProcessingApplicationServiceImpl` 的写入口及 `DesignFileServiceImpl.deletePackageInternal` 统一拦截对受保护历史包生产资料的增删改、确认和包删除；同步返回包只读能力。特别验证零卡但已有图纸/加工申请的 2020 订单，逻辑删除后 `hasIssuedCard` 变为 false 的 2030 订单，以及其他设计文件仍可按正常权限继续办理。
- [ ] 生产待办和统计采用有效行。`ProductionRecordServiceImpl.fillDesignFiles` 会返回 `fileUrl/downloadUrl`，PC `productionDetailDrawer.vue` 当前在认领后使用缓存的 `detail.dataPackageFile.fileUrl`。对未认领待审卡只返回包名等展示信息，省略生产数据包地址；PC 下载始终请求首次认领/下载接口并使用本次成功响应的 URL。暂停或删除后旧页面请求返回业务原因，不触发浏览器下载。该约束覆盖业务系统新发起的请求；此前已下载的文件或已签发的存储链接仍受原有效期管理。
- [ ] 数据库已核实 `production_record` 唯一键 `uk_package_product(design_package_id, product_id)` 和 `uk_production_processing_application(processing_application_id)` 均未包含 `is_deleted`。逻辑删除后旧来源仍占用唯一键。转换为 0 后，重放设计完成事件须在建卡前短路；保留受保护历史包与旧来源的只读关系，原 0→1 校验继续独立执行，禁止自动重建/复活旧包旧卡。无需为本需求解除唯一键。生产模型关联以有效父件过滤，审批快照供追溯，经营报表采用修改后的主单值。

### 5. 接入 PC、H5 及原有手动完单

- [ ] 两端沿用原修改表单和审批页面。设计阶段展示 1→0 的适用条件及提交后暂停认领提示；后台的卡号和原因原样反馈。其他字段仍可按原规则提交。管理员直接修改入口不得借此免审；管理员并非现有申请角色时给出明确说明，继续由原有申请角色提交。
- [ ] PC `modifyApplyAudit` 和 H5 `auditApply` 追加可选的 `confirmedRecordIds`，从详情当前摘要生成，不用申请时的范围。H5 `src/views/order/applyDetail.vue` 目前用 `0` 驳回，改为 `2`（后端 `AuditApplyDTO.RESULT_REJECTED`）；批准仍用 `1`。两端范围不一致时重新取详情、保留窗口并请审核人确认；驳回无需提交卡号。生产端暂停提示显示后端返回原因，勿被统一“下载失败”覆盖。
- [ ] 修正 H5 完成订单路径：只有状态 2030 且后端认可的非本地实体交付值 0/2 才显示「完成订单」，携带最新 `version` 调用已有 API。PC 同步核对历史空值的显示及版本刷新；2010/2020 仍先走正常设计，2030 不重复提交设计。若仅设计服务另有交付物要求，另行确认，该需求不新增模型或报告必传门槛。

### 6. 验收、上线与回退

- [ ] 扩充 `OrderModifyApplyServiceImplBoundaryTest`、`OrderModifyFullServiceImplBoundaryTest`、`ProductionRecordClaimTransactionTest`、`DesignCompletedListenerTest`，同步已有测试中旧的单向拦截断言，保留对设计外和未授权入口的断言。新增 `yigongbao-module-production/src/test/java/com/yigongbao/module/production/record/service/impl/PrintCancellationConcurrencyMySqlTest.java`。用独立连接、显式事务和同步点验证双方分别先提交、审批/驳回对认领的影响、审批回滚、并发建卡和超时放行。基于隔离库复用 `ProcessingApplicationSaveMySqlTest` 的环境门禁，H2/Mock 仅验证服务逻辑。
- [ ] 新并发测试还需配套更新手工创建的 Spring 测试容器和隔离库测试表，至少具备申请、主单、卡、件、工序、流转及本次读取的关联资料。断言通过服务正常入口、每个线程独立事务执行，并用新连接最终核对申请状态、主单交付值/版本、各表删除标记与审计 JSON。
- [ ] 在 `yigongbao-parent` 用 JDK 21 和 Maven 执行下列命令。第二条须配置本机专用 MySQL 库的 `YGB_PRODUCTION_IT_URL`（形如 `jdbc:mysql://localhost:3306/ygb_production_it_delivery`）及其 `YGB_PRODUCTION_IT_USER`、`YGB_PRODUCTION_IT_PASSWORD`。仅对隔离测试库使用测试夹具。核对该类的 Surefire 报告，运行数大于零、错误/失败/跳过均为零；仅有 BUILD SUCCESS 不满足此项。

```powershell
mvn -pl yigongbao-module-production -am "-Dtest=OrderModifyApplyServiceImplBoundaryTest,OrderModifyFullServiceImplBoundaryTest,ProductionRecordClaimTransactionTest,DesignCompletedListenerTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -pl yigongbao-module-production -am "-Dtest=PrintCancellationConcurrencyMySqlTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

- [ ] PC 和 H5 各新增 `tests/print-cancellation.browser.cjs`，沿用各仓库现有浏览器测试启动方式。分别在仓库根执行 `npm run build` 后运行 `node tests/print-cancellation.browser.cjs`。抓取请求断言批准/驳回参数、零卡 `[]`、过期范围刷新及 H5 完单版本。PC 同时验证旧抽屉收到暂停响应时不会使用缓存 URL 下载。

| 联调场景 | 验收结果 |
|---|---|
| 初次 2010/2020，零卡；另一单有资料尚无卡 | 可提交；提交时业务数据无变化；批准后以 0 继续设计，旧资料可追溯。 |
| 2030，两张待认领卡；审批后手动完单 | 提交后两张卡均不可领；批准后仅目标卡、生产件和未开始工序标记删除，其他订单卡件照常可用；列表、详情、导出和统计均无目标记录，审批日志能查到原卡号；保留 2030 和原设计时间，再手动到 8010。 |
| 非医疗器械订单，由已归档加工申请生成待认领卡 | 待审期间暂停首次认领；批准后卡、件和未开始工序逻辑删除，原加工申请、归档文书及文件编号保留。旧流程未关联加工申请的卡仍按原生产类别追溯。 |
| 多批次，任一旧卡已认领；主单因追加设计回到 2020 | 提交即失败并显示卡号，不生成申请，其余卡不受影响。 |
| 普通字段申请、1→2、0→1、历史空值、直接修改、组合改型 | 走原权限、字段及路线规则；普通申请不影响首次认领。 |
| 待审期间增加卡、旧页面点击认领、审核页面过期 | 新卡一样暂停；旧认领请求被拒；批准范围发生变化则刷新确认。 |
| 驳回、恰好过期、重复批准、审批中途失败 | 驳回/到期恢复认领；重复操作不产生副作用；失败后核对全部删除标记、主单、审批和日志均已回滚。 |
| 异常历史件已作业、逻辑删除的卡件、历史加工申请和图纸 | 实际作业阻止转换；历史文档可按权限查看；已删除卡及子记录不可经生产入口查看、认领、开工或纳入汇总，设计原件和模型文件仍可查。 |
| H5 驳回、批准零卡、旧客户端审批、扫码读卡 | 驳回请求为 2 并解除暂停；零卡批准发送 `[]`，缺集合的旧客户端不能批准转换，仍能审批普通申请；已删卡的 ID/卡号/扫码查询一致不可用。 |

- [ ] 发布前只读核对目标环境状态枚举、卡件工序情况、历史待审 1→0、申请字段容量和查询计划。服务端提交、审批和认领保护同版本就绪后，再开放前端；多实例发布期间避免由旧实例处理新申请或首次认领。推荐短时停用相关写入口或使用现有发布切换机制。
- [ ] 上线后按时间核对认领和待审转换；检查获批申请 `executed` 里的卡 ID 在卡、件、工序表是否全部逻辑删除，同时检查有效任务查询。若发现已批准转换但仍有有效卡，按订单核实。回退时先停止接收新转换，保留认领保护直至存量待审清空；已保存的审核影响继续可追溯，旧卡不作批量恢复。

**交付边界**　本计划按原审批权限实施，仅扩展设计阶段的 1→0。使用现有 JSON 记录影响、在同一事务中对待认领卡及其待生产件、未开始工序执行逻辑删除、保留原设计完成状态是建议的实现选择。优先复用现有表结构，若目标库容量或实际查询性能要求新增结构，应以核查结果调整。
