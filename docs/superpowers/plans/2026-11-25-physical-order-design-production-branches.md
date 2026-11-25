# 医疗器械与非医疗器械实体订单分流实施计划

**目标**　设计师打开工单即可填写与订单类型相符的内容。点击现有「完成设计」后，医疗器械按打印产品、指令单和图纸交接，非医疗器械按加工申请单交接。生产员能领到模型和正确件数，并将两类订单分别推进至出库。

**实施范围**　Java 后端、MySQL 迁移与初始化脚本、PC 设计/订单/生产页面。交付边界为生产出库。H5 此次不安排界面开发，共用接口的既有字段保持兼容。

**实施依据**　[已确认的业务方案](../../research/2026-11-25-实体交付订单设计与生产分流分析.md)。2026-11-25 复核后端工作区基线 `9980f178`、独立 PC 仓库基线 `b6b37be`，通过只读元数据查询核对当前连接的 `yigongbao` 库（MySQL 8.0.45）。该库的结构不能替代发布前对目标环境的检查。

**技术栈**　Java 21、Spring、MyBatis-Plus、Apache POI、项目文件服务；PC 使用 Vue 3、TypeScript、Element Plus、Vite 和已有的 Excel 预览组件。后文后端类名定位到相应的 Maven 模块，PC 路径以独立仓库 `医工宝前端PC` 为根。

## 1. 实施后的流程和约束

| 环节 | 医疗器械 `orderType=1` | 非医疗器械 `orderType=2` |
|---|---|---|
| 路由 | 建单 → 数据审核 → 分配 → 开始设计；后端以生效订单类型确定分支 | 同左。实体生产用 `PhysicalDeliveryConstants.needsProduction` 判别，含历史空值。交付方式 0/2 继续走原非本地生产路径 |
| 设计 | 上传真实打印包，按包填写打印产品、规格、关联模型和数量；生成每包指令单及每个所需产品分类的图纸 | 上传真实打印包，每包填写一份加工申请，逐行选择包内文件、材质、数量；按客户模板预览、下载 |
| 完成设计 | 保留每包打印信息、最新版指令单、每个所需分类最新版图纸的确认校验 | 逐包校验申请及模型，冻结本次数据与 Excel；无包或资料不全时留在 2020，并提示具体缺项 |
| 建卡 | 一包按有效产品 ID 分组，一种产品一张卡；沿用已有逐件展开 | 一个包、一份申请、一张卡；一行对应一个文件及其件数；按行展开生产件 |
| 生产 | 卡初始 2030，认领 → 3010 → 打印 → 3030 → 后处理 → 5010 质检 | 认领和打印相同；打印完成后直接将卡送到 5010，保存打印完成时间与工序记录 |
| 后续 | 质检 → 包装 → 入库 → 出库；沿用医疗 UDI 规则 | 同样逐件质检、包装和仓储；沿用非医疗禁录 UDI 的规则 |

**关键约束**　同一订单有单一生效类型。正式完成只接受获派设计师、允许的订单状态、有效订单版本，并保留待审取消申请拦截。归档文件、卡和生产件必须指向同一份申请内容。继续支持原始包与追加批次；重新预览、并发保存、重复事件和失败重试均须保持件数一致。

## 2. 数据库基线与迁移设计

### 已核实的结构

| 现有表 | 影响实现的实际约束 |
|---|---|
| `order_main` | `order_type` 非空、`needs_physical_delivery` 可空；`order_code` 为内部编号，`public_order_code` 为对外虚拟单号；已有订单版本、医院、机构和邮寄地址等取数来源。 |
| `design_package`、`design_package_file`、`design_package_batch` | 包和包内文件各有 BIGINT 主键；包内文件另有对象存储文件 ID。包持有可空 `batch_id`，原始包为 NULL。追加表及相关列见 `yigongbao-parent/sql/migration/2026-10-10-design-append-batch.sql`。 |
| `design_product`、`design_product_file` | 产品和规格均为必填 BIGINT。旧明细可关联多个模型，并按每个模型乘以份数，不能直接表达只有「文件、材质、数量」的加工申请。 |
| `design_instruction`、`design_drawing` | 已有文档文件引用、版本及确认状态。图纸唯一版本范围含包和产品分类。医疗路径继续使用这两张表。 |
| `production_record`、`production_product`、`production_process` | 卡的包 ID/编号、订单类型必填，产品 ID 可空；现有唯一键 `uk_package_product(design_package_id, product_id)`。MySQL 允许组合唯一键含 NULL 的多行，无法用它防止重复建非医疗卡。生产件的 `print_file_id` 为非空 BIGINT，指向包内文件行。 |
| `file_detail`、`sys_dict`、`sys_resource` | 文件服务主键是 VARCHAR(32)。医疗指令单和图纸已有文件业务类型。设计端已有填写、文档预览、完成设计三个权限点。 |

### 拟新增结构

新增一份可重复执行的增量脚本 `yigongbao-parent/sql/migration/2026-11-25-processing-application.sql`；同步 `sql/ddl.sql`、`sql/ddl-prod.sql` 及需要的 `sql/init.sql` 字典/权限种子。字段名为本次拟定的契约。新表沿用项目 BIGINT 自增主键、InnoDB、utf8mb4、通用审计列和逻辑删除约定。

| 表或列 | 关键字段和约束 | 用途 |
|---|---|---|
| `design_processing_application` | `id, order_id, package_id` BIGINT，`UNIQUE(package_id)`，按 `order_id` 索引。包为逻辑申请的稳定身份。`revision INT NOT NULL` 从 1 起，`status` 取 DRAFT / ARCHIVED，`delivery_time DATETIME NULL`，`processing_requirements TEXT`，`postal_address TEXT`，`header_snapshot JSON`，`archived_document_id BIGINT NULL`，`archived_at DATETIME NULL`。 | 一包一份可保存草稿的申请。快照存工单日期、工单号、机构、地区、医院、提单员/电话、产品展示名和制表人；批次由所属包读取。保存来源明确的实际值。 |
| `design_processing_application_item` | `application_id BIGINT NOT NULL`，`sort_order INT NOT NULL`，`package_file_id BIGINT`、`file_name VARCHAR(256)`、`material_code VARCHAR(32)`、`material_name VARCHAR(64)`、`quantity INT`、`remark VARCHAR(500)`。按申请与行序、包内文件 ID 建索引。草稿允许未填的业务值为 NULL。 | 文件按 ID 区分，同名文件可分别生产。同一文件用两种材质可分两行。保存时规范行序并返回行 ID；归档后冻结源行。 |
| `design_processing_application_document` | `application_id BIGINT NOT NULL, revision INT NOT NULL, file_id VARCHAR(32) NOT NULL, template_version VARCHAR(32) NOT NULL, generated_at DATETIME NOT NULL`，`UNIQUE(application_id,revision)`。 | 按内容版本绑定文件。一个版本预览、下载、归档复用同一文件。文件 URL 经文件服务解析；归档永远按指定文档 ID 读取。模板变动须显式升版本；若重渲染旧草稿需同时升级内容版本，历史归档仍指向原文件。 |
| `production_record.processing_application_id` | 可空 BIGINT，新增唯一索引。非医疗新卡必填，医疗与历史卡留 NULL。原有包＋产品索引保留。 | 逻辑申请级幂等；同一申请重新渲染不重建卡。非医疗卡的产品主数据 ID 可空。 |
| `production_product.processing_item_id` | 可空 BIGINT，普通索引。新非医疗件必填；`print_file_id` 仍写真实 `design_package_file.id`。 | 多个实物可以引用同一申请行，重建每行生产数量和来源。核对源文件名 256 与生产件名 255 字符差异，迁移将生产件 `file_name` 对齐至 256，避免投产时截断。 |

迁移按“新建表 → 增加可空列 → 建索引 → 写种子 → 元数据复核”执行。按列和索引定义验证，SQL 中发现同名异构时报告差异。DDL 有隐式提交，每个步骤都应能独立重跑；首次上线不把已有卡或旧指令单批量转换为新申请。文件字典建议预留 `10.22` 给加工申请单（核对时未查到有效同码），发布脚本检查含已删除记录的冲突。写/读权限建议各增加 `design:ProcessingApplicationEdit`、`design:ProcessingApplicationView`，初始授权分别复制现有 `design:PrintInfo`、`design:DocumentPreview` 的角色映射。完成设计复用 `design:Complete`；生产/订单详情依原有数据范围只展示已归档文件。

## 3. 表单、Excel 和接口契约

### Excel 字段与产品数据

| 模板区域 | 后端取值、填写和验证 |
|---|---|
| B2 / E2 / H2 / K2 | 工单号暂定 `public_order_code`，机构 `org_name`、地区 `area_name`、提单员 `operator_name`。纠正模板 E2 异常指到 P7 业务员的公式。 |
| B3 / E3 / H3 / K3 | 工单日期默认首次制表当天（业务时区）；交付时间默认订单预计日、设计师确认/改写；单位取医院，电话取业务员电话。 |
| 第 6–18 行 | A 序号，B 文件名称，F 材质，H 数量，J 备注。后端返回模板选项：白色树脂、透明树脂、白色PLA，代码与名称分别保存。对提交范围内的有效生产模型逐一核对覆盖，包内附带的非模型资料不计数；模型识别与上传后的文件清单保持一致，避免将辅助文件一律设为必填。数量为正整数，单卡各行数量之和 1–99；超过时提示拆包。 |
| B20 / B21 / B22 | 加工要求按自由文本；本申请的邮寄地址初始取主单并可改写，邮寄交付时需有地址；产品名称依模板取患者姓名。生产详情展示本申请的有效交付时间和地址。申请地址编辑不反写主单。 |
| E22/E23、H22/H23、K22/K23 | 制表人和日期取实际制表记录，审核及生产栏默认预留实际经办人签署。当前版本不据此新增审核状态。 |

复用运行时模板目录 `yigongbao-parent/yigongbao-boot/src/main/resources/template/`。将客户样表制作成干净的 `加工申请单.xlsx`，清掉样例行和 P 列资料，将跨区公式改为后端赋值，保留合并、行高、边框、纸张、材质选项和 A1:N23 打印区。13 行是每页容量；14–99 行按 13 行分页，可逐页复制为同一工作簿的打印工作表，每页重复表头和签署栏、序号连续。用 JDK/POI 从已保存快照生成，PC 只展示后端生成的文件。医疗继续使用 `InstructionExcelBuilder` 和 `DrawingExcelBuilder`。

### 新增设计接口

基础路径拟为 `/design/workorder/{orderId}/package/{packageId}/processing-application`，追加编辑沿用 `?batchId={id}`。返回遵循既有 `Result<T>`，下载接口返回二进制。下表中的包、订单和版本均经服务端校验。

| 方法 | 输入 | 输出与副作用 |
|---|---|---|
| GET 基础路径 | 可选 batchId | `ProcessingApplicationVO`：申请 ID、revision、状态、包信息、预填表头、可编辑字段、材质选项、包内文件、明细、是否可编辑、已生成的文档摘要。首次打开返回默认值和 revision=0，不创建申请。 |
| POST 基础路径 | `expectedRevision, deliveryTime, processingRequirements, postalAddress, items[]`；每行 `id?, packageFileId, materialCode, quantity, remark`。数组顺序为打印顺序。 | 整包保存草稿，返回最新 VO。插入/更新都做版本比较；可保存部分填写，拒绝跨包文件、跨申请行、越界输入和陈旧版本。服务端填文件名、材质名、制表身份等字段。 |
| POST `/document` | `expectedRevision` | 校验完整性，生成或复用该 revision，返回 `{documentId, revision, fileName, previewUrl, downloadUrl}`。已归档时读取固定文件；无权读草稿的用户使用归档读入口。 |
| GET `/document/{documentId}/download` | 已落库版本 | 按归属和可见范围下载精确版本；过期的签名 URL 可重新获得。订单及车间从各自有权读取的详情获取归档文件信息。 |
| 既有 POST `/design/workorder/{orderId}/complete-design` | 维持现有 version 参数格式 | 所有类型复用一个按钮。非医疗执行最终校验、生成/复用当前文件、归档和建卡。缺项通过现有业务错误格式返回，例如「包 P02，第 3 行：数量须为正整数」。版本冲突提示刷新；失败时页面保留编辑上下文。 |

最小保存样例（表头默认项通过 GET 取回）：

```json
{
  "expectedRevision": 0,
  "deliveryTime": "2026-12-02 16:00:00",
  "postalAddress": "示例收件地点",
  "processingRequirements": "模型分别包装",
  "items": [
    { "packageFileId": 101, "materialCode": "WHITE_RESIN", "quantity": 2, "remark": "" },
    { "packageFileId": 102, "materialCode": "CLEAR_RESIN", "quantity": 1, "remark": "加急" }
  ]
}
```

建议第三项材质代码为 `WHITE_PLA`；接口返回选项给 PC。日期时间沿用项目 JSON 序列化约定。订单详情及包 VO 增加可空 `processingApplication` 摘要，生产详情增加 `processingApplicationFile` 及本单交付信息；医疗指令单、图纸旧字段继续按原意返回。

**保存与完成的边界**　保存接受缺项，并立即返回服务端规范化后的值；生成正式格式的预览及完成设计使用同一个完整性校验器。至少一行有效明细，所有拟生产文件均有对应行，每行文件、材质、数量齐全，交付时间已填写，邮寄单有地址。备注、自由文本加工要求、审核签署和生产签署可空。首存时对表头取快照，之后按快照出单；若订单修订后需要更新表头，在草稿态刷新并升 revision，归档态使用已冻结的内容。前端可即时提示，最终结果以后端为准。

## 4. 开发任务与完成条件

依赖顺序为 T1 → T2 → T3 → T4。T5 可以在 T1 后与表单开发并行，T6 可在第 3 节接口冻结后开始，T7 需要完整后端与 PC。每项先用对应样例复现旧行为或缺失，再实现并验证。

### T1　迁移、文件类型和数据映射

- [ ] 创建第 2 节列出的迁移、DDL 和种子。在 design 模块的 `entity/`、`mapper/` 分别新增三组 `ProcessingApplication`、`ProcessingApplicationItem`、`ProcessingApplicationDocument` 实体和 Mapper，按同模块命名补上 Entity/Mapper 后缀。扩展 production 模块 `ProductionRecordEntity`、`ProductionProductEntity` 及 common 模块 `FileBizTypeEnum`。
- [ ] 在临时 MySQL 8 库从现有 DDL 和历史追加批次迁移升级，再执行新脚本两次。验证每包申请唯一、同申请/版本文件唯一、同申请第二张卡被拒、旧医疗卡可继续插入多行 NULL 来源，既有 `uk_package_product` 和 `print_file_id NOT NULL` 仍生效。对比新建空库与升级库的目标列、索引和权限授权。
- **交付**　可重入 SQL 与持久化字段；不在此步骤推断任何存量订单的实际交付状态。

### T2　表单保存、权限与文件生命周期

- [ ] 在 design 模块新增 `controller/ProcessingApplicationController.java`、`service/ProcessingApplicationService.java`、`service/impl/ProcessingApplicationServiceImpl.java`、对应 DTO/VO。实现 `get(orderId,packageId,batchId)` 与 `saveDraft(orderId,packageId,batchId,dto)`。复用 `DesignQueryHelper` 可见性/设计师检查、已有批次可写规则和经典案例保护。
- [ ] 修改 `DesignPrintInfoServiceImpl`、`DesignDocServiceImpl` 的医疗写操作及可触发新文书生成的入口。对新非医疗实体单使用加工申请逻辑；已存在的旧医疗格式文件可从历史详情只读查看。避免预览旧单据时静默生成新医疗版本。
- [ ] 申请按固定顺序锁定订单、批次及包/申请，首次并发创建以包唯一键兜底。保存校验 expectedRevision，单事务更新表头及行；同内容重试可复用原结果，过期且不同的编辑返回冲突。已归档申请禁止改写；追加包使用新申请。修改 `DesignFileServiceImpl.deletePackage` 相关路径，清理可删除草稿关系、文件引用；对已归档或已出卡包沿用锁定规则。
- [ ] 检查 `OrderModifyApplyServiceImpl` 和 `OrderModifyFullServiceImpl` 的改型入口及审核落库点：申请前与正式生效时均复核，以防审核期间生成资料。建议从首份有效生产资料起拦截直接改型或改成本地生产以外的交付方式；其他字段仍用现有修改流程。采用 order 模块接口、design 模块实现，参考 `DesignFileQueryService`，避免 order 反向依赖 design/production。
- **验证**　新增 `ProcessingApplicationServiceImplTest`，覆盖首开只读、草稿不完整、无效材质、同名不同 ID、跨包/跨批次、未获派、取消/归档、双窗口冲突；补 `OrderModifyFullServiceImplBoundaryTest` 和 `DesignFileServiceImplTest` 的并发改型和删包边界。

### T3　模板渲染、预览与归档文件

- [ ] 在 design 模块新增 `helper/ProcessingApplicationExcelBuilder.java` 和 `ProcessingApplicationExcelBuilderTest.java`。实现 `byte[] build(ProcessingApplicationSnapshot snapshot)`，从不可变快照一次性构建所有页。制表日期、表头、数字数量和文本的类型固定，文件名、备注、地址等写 Excel 文本单元格。
- [ ] 在申请服务实现 `ensureDocument(applicationId,expectedRevision)`，使用 `FileService.uploadBytes` 和既有文件关联/下载能力。只把当前申请版本与快照匹配的文件引用写回数据库。重复请求命中同一版本；并发上传的落选对象或回滚后的孤立对象按文件服务补偿清理，清理前复核没有其他引用。不要把过期签名 URL 当持久化标识。
- [ ] 将已归档加工申请文件接入 backup 模块 `FormalOrderAssetManifestResolver` 的设计文件清单及对应关系类型，核对恢复/清理对新引用的处理。草稿预览文件不得冒充正式交付件。
- **验证**　POI 重开 1、13、14 行样例，检查 E2、数量数值、跨页序号、签署栏、打印区及无 P 列样例；以 PC 查看器和 Excel 打印预览验证分页。模拟对象存储失败、两次预览、修改后旧预览迟到、备份清单读取归档文件。

### T4　完成设计、建卡和数据可见性

- [ ] 在 `DesignWorkorderServiceImpl.completeDesign/validatePhysicalDelivery` 路由到医疗原校验或新申请校验。先确定本次应交接的包集合，再以相同集合校验、归档和派发。原始完成处理本次有效原始包；追加完成处理未收口批次的新增包。区分“没有追加”和“打开了空追加”，禁止空追加退化为全单重放。首次设计中如同时存在尚未投产原始包和新增包，两者一并交接；若其中一包缺资料，列出缺项并保留整单在 2020。
- [ ] 复核 `DesignPackageBatchServiceImpl.completeUnfinishedBatches` 与 `DesignCompletedEvent.packageIds` 的现有 null/空列表语义。非医疗本次交接应携带明确的非空范围。文书生成可提前在预览时完成。最终事务内复核订单版本、包集合、申请 revision 与文档版本，冻结表头及明细、推进订单、关闭本次批次并发布同步事件；任一包渲染、建卡或建件失败则本次完成动作整体回滚。已缓存的同版预览文件可供重试。
- [ ] 在 production 模块 `listener/DesignCompletedListener.java` 保留医疗分组，新增按归档申请建卡路径。共用卡初始化、编号、工序和提交后通知。新卡写申请 ID、真实包和 batchId、订单类型 2、初态 2030、申请交付时间。每件写来源行 ID、包内文件 ID、文件名、材质，数量按行展开，初态沿用现有 PENDING。产品展示名与 Excel 的患者字段分别处理：建议生产件取模型名称，编号按现有其他产品处理，规格和注册证留空。不得因 `product_id=NULL` 被旧分组过滤。用来源唯一键、事务和重读处理并发，核对已存在卡的来源/件数后再复用。
- [ ] 修改 `DesignFileQueryServiceImpl`、`DesignWorkorderServiceImpl`、`DesignPackageBatchController.toVO` 和包详情组装：非医疗资料进度按申请、有效行和归档文件查，避免当前只查 design_product 导致永远显示未填；列表批量查各包。通过 order 模块 `DesignFileDetailVO` 传递归档摘要。在 `ProductionRecordServiceImpl.fillDesignFiles`、`ProductionRecordVO` 加入归档文件和实际交付地址/时间；认领权限、模型包下载、逐件重量与编号沿用原有逻辑。使用历史卡来源判断是否展示旧文件。
- **验证**　`DesignWorkorderServiceImplTest`、`DesignCompletedListenerTest`、`ProductionRecordServiceImplTest` 分别断言医疗缺最新确认被拦、非医疗无包被拦、两行数量 2+1 形成 1 卡/3 件/打印和包装两工序、99 件通过/100 件被拦、多包其中一个失败整单回滚、事件重放不多卡、空追加/新追加不重发历史卡。至少一次用真实测试 MySQL 验证回滚和唯一键竞争。

### T5　非医疗打印完成后进入质检

- [ ] 在 `ProductionPrintLifecycleServiceImpl.completePrint` 汇合设备回调和主管强制完成路径。锁卡后仅处理打印中记录；两类都落打印结束时间和 PRINT 工序完成。医疗继续 3030 和现有后处理排程；非医疗记录打印完成事实后把卡写到 5010，清理当前打印工序，保留生产件既有 IN_PROCESS 状态供逐件质检。主管重复提交流程兼容非医疗已达质检的情况，原角色和加工中心校验仍生效。
- [ ] 在 `ProductionRecordServiceImpl.triggerFlowIfAllReach/reconcileOrderProductionStatus` 配合 `FlowPhaseTransitionRules` 为非医疗主单采用可达序列 3010 → 3020 → 3030 → 5010 → 5050。主单先用 COMPLETE_PRINT 到 3030，再使用现有非医疗 START_POST_PROCESSING 的跨阶段规则到 5010。按实际返回状态继续补偿，避免按医疗固定下标虚构 4010 或再发 COMPLETE_POST_PROCESSING。保留批次隔离、异常卡排除以及未达标的其他卡对主单的约束。
- **验证**　扩展 `ProductionPrintLifecycleServiceImplTest`、`ProductionRecordServiceImplTest`、`FlowPhaseTransitionRulesTest`：正常设备完成与强制完成、重复/乱序回调、两张卡先后完成、追加批次、主管跨中心拒绝。断言医疗仍可进三道后处理，非医疗已可质检，合格后能包装入出库，非医疗 UDI 录入被拒。

### T6　PC 设计、订单和生产界面

| 文件（PC 根目录下） | 实施内容 |
|---|---|
| `src/api/design.ts`、`src/api/order.ts`、`src/api/production.ts` | 增加强类型申请、明细、文档摘要和详情返回类型；封装第 3 节接口。明确初始 revision=0、可空来源、批次参数。 |
| `src/views/business/design.vue`、`designComponents/fileDialog.vue` | 统一列表、详情入口及上传完成回调的路由判断。医疗显示原操作，非医疗显示填写/查看加工申请；追加自动打开本次 batchId 的对应表单。旧单、只读及无权限场景按服务端能力渲染。 |
| 拟新增 `designComponents/processingApplicationDialog.vue` | 复用已有包选择和文件清单。分只读表头、可编辑交付项、逐行模型/材质/数量/备注、加工要求与地址。提供保存草稿、预览、下载；切包或批次时防止旧请求覆盖新包。点击预览/完成前处理尚未保存的修改，保存失败保留输入，版本冲突展示刷新选择。 |
| `designComponents/designWorkorderDetailDialog.vue`、`designComponents/xlsxPreviewDialog.vue`、`orderComponents/orderDetailDialog.vue` | 保留设计完成按钮及版本提交；展示后端定位到包/行的缺项、资料状态和归档文件。预览复用已有 xlsx 查看器，支持多工作表。在订单详情按原权限展示已归档文件，历史旧文件可追溯。 |
| `src/views/business/manufacture.vue`、`manufactureComponents/productionFlowCardDialog.vue`、`manufactureComponents/productionDetailDrawer.vue`、`quality.vue` | 列表、扫码、深链统一从当前记录详情获取类型。清理深链硬编码医疗和扫码复用上一条类型；显示真实包、加工申请下载、生产地址/交付时间和件数。非医疗只显示打印、包装工序；打印后质检队列能进入，包装按钮在 5050 可用。保留医疗文书入口和三道后处理。 |

上表简写的组件和 `quality.vue` 均在 `src/views/business/` 下。

- [ ] 用两张不同类型测试单覆盖表格菜单、详情按钮、普通上传、追加上传及只读页面；同名模型选中后刷新能回显原文件 ID。
- [ ] 用非医疗卡扫码及直接 URL，在先查看医疗卡后打开非医疗卡，检查文件和工序均正确。质检人员无需进入设计编辑页即可完成质检。
- [ ] 运行 PC 的现有 `npm run build`，检查构建产物；通过浏览器验证草稿保存失败、旧版本冲突、预览 14 行和下载原档。当前 package.json 仅定义 dev/build/preview，页面验收需实际操作，构建通过不能代替联调。

### T7　迁移存量、联调和发布

- [ ] 先以只读报表列出本地实体非医疗单，按设计中含旧资料、2030 无卡、在制有卡、3030 已打完未进质检、已出库分类。通过 order_id、package_id、batch_id、申请来源和逻辑删除条件核对；多包多卡用 EXISTS 或预聚合，避免行数相乘。
- [ ] 在制旧卡及已出库单沿用原文件。在设计中的旧包可将能确定的文件、材质和数量预填草稿交设计师核对。2030 无卡先核实是否已线下交付，再决定是否补办；3030 卡仅在打印工序已完成、产品状态支持质检且属非医疗时，通过受控服务补转并重算订单汇总。分批记录处理前后状态和原因，重跑不得重复生产。
- [ ] 发布顺序为备份与结构核对 → 增量迁移 → 兼容读写的后端及字典/授权 → PC → 两类合成订单冒烟 → 开放非医疗新流程。后端和 PC 在同一发布窗口切换新写入口；必要时先短暂停止受影响的非医疗完成操作，避免旧页面要求医疗资料、新服务又要求加工申请。医疗正常办理。
- [ ] 回退时先停非医疗新写入，保留新表、文件和已建卡；上线可读取已产生申请的兼容版本，逐笔核对已归档/已投产单。尚无新业务数据时可直接恢复旧服务和 PC。有新数据后禁止通过删除表、清档或重放历史完成事件回退。观察设计完成失败原因、归档失败、重复建卡冲突、2030 无卡、打印完成后仍滞留 3030 的新单。
- **发布验收**　测试订单从建单至出库真实走一遍。留存两个订单编号、包/申请/卡 ID、生成的三类 Excel、件数核对及状态历史作为验收记录。验收使用合成信息。

## 5. 验证命令与交付清单

后端命令从 `yigongbao-parent` 执行。第一个命令在新增测试编写后运行。对数据库竞争、函数索引、事务回滚用测试 MySQL 8 实例补验；外部服务测试使用测试文件存储。PC 命令从独立仓库执行。

```powershell
mvn -pl yigongbao-module-design -am "-Dtest=ProcessingApplicationServiceImplTest,ProcessingApplicationExcelBuilderTest,DesignWorkorderServiceImplTest,DesignFileServiceImplTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -pl yigongbao-module-production -am "-Dtest=DesignCompletedListenerTest,ProductionRecordServiceImplTest,ProductionPrintLifecycleServiceImplTest,FlowPhaseTransitionRulesTest,OrderModifyFullServiceImplBoundaryTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -pl yigongbao-module-backup -am "-Dtest=FormalOrderAssetManifestResolverTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -pl yigongbao-boot -am test
```

```powershell
npm ci
npm run build
```

| 验收输入 | 必须观察到的结果 |
|---|---|
| 医疗订单两个产品分类，只确认一张图纸 | 留在 2020；补齐后按既有产品分组建卡。生成文件仍是指令单和按分类的图纸。 |
| 非医疗申请两行，份数 2 和 1 | 一张卡、三件、三个非空包内文件引用（其中一个 ID 重复两次）；卡有真实包可认领。下载的 Excel 和页面逐行一致。 |
| 两个包分别保存，后一个包未填、或同一申请两人同时改 | 未填的包阻止整次完成；过期编辑不能覆盖新版本；无孤立有效卡。 |
| 相同文件名、不同 ID，14 行，单卡 99/100 件；导出期间改材质 | ID 和材质可追溯；两页无丢行；99 可完成，100 提示拆包；旧生成结果不能归档为新版本。 |
| 认领后设备回调重复、追加设计后重复完成 | 每申请仍只有一张卡；医疗与非医疗卡各走对应工序；原批次不二次建卡，主单不会越过未完成卡。 |
| 浏览器切换角色、扫码、订单详情、生产端下载 | 文件属于当前单/包及可见范围；生产见归档版本；不同类型之间不会串表单、文件或工序。 |
| 历史实体空值、交付 0/2、2030 无卡、已出库 | 旧实体空值按兼容规则分流；0/2 延续原手动完成路径；历史异常可列出，已出库订单不会自动再生产。 |

**业务字段口径**　计划默认非医疗工单号用对外虚拟单号，审核/生产签署保留纸签。本项目现有医疗 Excel 使用内部订单编号。若业务统一选用内部号或要求线上签核，应在模板验收时明确；编号可局部替换，线上签核将涉及额外角色和状态。本轮成果为实施计划，清单中的迁移、开发和测试均待实施。

### 测试库逐卡对账

执行迁移、完成样例订单后，用以下只读查询核对本次非医疗卡的来源和逐行件数。绑定测试订单的 `@order_id`；对前述 2+1 样例，预期两行有相同的 `record_no`，对应件数为 2 和 1，两行的 `wrong_file` 都为 0。LEFT JOIN 保留漏建的卡或件，便于定位“设计成功但没有生产数据”。

```sql
SELECT a.package_id, i.sort_order, i.quantity AS expected_count,
       r.record_no, COUNT(p.id) AS actual_count,
       SUM(CASE WHEN p.id IS NOT NULL AND p.print_file_id <> i.package_file_id
                THEN 1 ELSE 0 END) AS wrong_file
FROM design_processing_application a
JOIN design_processing_application_item i
  ON i.application_id = a.id AND i.is_deleted = 0
LEFT JOIN production_record r
  ON r.processing_application_id = a.id AND r.is_deleted = 0
LEFT JOIN production_product p
  ON p.production_record_id = r.id AND p.processing_item_id = i.id AND p.is_deleted = 0
WHERE a.order_id = @order_id AND a.status = 'ARCHIVED' AND a.is_deleted = 0
GROUP BY a.package_id, i.id, i.sort_order, i.quantity, r.record_no
ORDER BY a.package_id, i.sort_order;
```
