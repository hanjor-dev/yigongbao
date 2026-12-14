package com.yigongbao.module.design.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.module.design.dto.ProcessingApplicationSaveDTO;
import com.yigongbao.module.design.entity.*;
import com.yigongbao.module.design.helper.DesignQueryHelper;
import com.yigongbao.module.design.helper.DesignDisplayFiles;
import com.yigongbao.module.design.helper.ProcessingApplicationSnapshot;
import com.yigongbao.module.design.helper.PackageProductionQualifications;
import com.yigongbao.module.design.mapper.*;
import com.yigongbao.module.design.service.ProcessingApplicationService;
import com.yigongbao.module.design.vo.ProcessingApplicationDocumentVO;
import com.yigongbao.module.design.vo.PrintInfoOptionsVO;
import com.yigongbao.module.design.vo.ProcessingApplicationVO;
import com.yigongbao.module.design.vo.ProcessingApplicationVO.*;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.order.service.OrderCancelApplyService;
import org.springframework.web.multipart.MultipartFile;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProcessingApplicationServiceImpl implements ProcessingApplicationService {
    static final String EDIT = "design:ProcessingApplicationEdit";
    static final String VIEW = "design:ProcessingApplicationView";
    private static final List<Material> MATERIALS = List.of(new Material("WHITE_RESIN", "白色树脂"),
            new Material("CLEAR_RESIN", "透明树脂"), new Material("WHITE_PLA", "白色PLA"));
    private static final Map<String,String> MATERIAL_NAMES = MATERIALS.stream()
            .collect(Collectors.toUnmodifiableMap(Material::code, Material::name));
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final OrderMainMapper orders;
    private final DesignPackageBatchMapper batches;
    private final DesignPackageMapper packages;
    private final DesignPackageFileMapper packageFiles;
    private final ProcessingApplicationMapper applications;
    private final ProcessingApplicationItemMapper rows;
    private final DesignProductMapper legacyProducts;
    private final DesignProductFileMapper legacyFiles;
    private final DesignQueryHelper access;
    private final OrderCancelApplyService cancellations;
    private final ProcessingApplicationDocuments documents;
    private final ObjectMapper json;
    private final ProcessingModelFormats formats;
    private final PackageProductionQualifications qualifications;

    private final com.yigongbao.module.basic.product.service.ProductService productService;
    private final com.yigongbao.module.system.dict.service.DictService dictService;

    private PrintInfoOptionsVO catalog() {
        var options = new PrintInfoOptionsVO();
        PrintProductCatalog.processingOptions(options, productService, dictService);
        return options;
    }

    private record Context(OrderMainEntity order, DesignPackageEntity pkg, DesignPackageBatchEntity batch,
                           ProcessingApplicationEntity app, boolean historical) {}

    @Override
    @Transactional(readOnly = true)
    public ProcessingApplicationVO get(Long orderId, Long packageId, Long batchId) {
        if (!permitted(EDIT) && !permitted(VIEW)) throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        var context = context(orderId, packageId, batchId, false);
        if (!permitted(VIEW) && !editable(context, batchId)) throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        if (context.historical() && context.app() == null) return historicalProducts(context);
        return form(context, batchId, catalog());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessingApplicationVO save(Long orderId, Long packageId, Long batchId, ProcessingApplicationSaveDTO dto) {
        var context = context(orderId, packageId, batchId, true);
        access.checkIsAssignedDesigner(context.order());
        qualifications.requireBranchAllowed(context.order(), context.pkg(), 2);
        if (!editable(context, batchId)) throw new BusinessException("当前订单、批次或申请状态不允许编辑");
        if (dto.expectedRevision() == null || dto.expectedRevision() < 0 || dto.items() == null || dto.items().size() > 99) {
            throw new BusinessException("申请版本或明细数量无效");
        }
        var app = context.app();
        var existing = items(app);
        var options = catalog();
        var models = files(packageId);
        List<Item> incoming = normalize(dto.items(), models, existing, options);
        Header previous = app == null ? null : displayHeader(context.order(), readHeader(app, json));
        Header header = header(context.order(), previous);
        Header confirmed = dto.confirmedHeader() == null ? null : displayHeader(context.order(), dto.confirmedHeader());
        if ((confirmed == null && previous != null && !header.equals(previous))
                || (confirmed != null && !confirmed.equals(fromOrder(context.order(), confirmed, header.areaName())))) {
            throw headerChanged(DesignDisplayFiles.packageCode(context.order(), context.pkg()));
        }
        var delivery = context.order().getExpectedDeliveryDate();
        var address = context.order().getPostalAddress();
        validateComplete(DesignDisplayFiles.packageCode(context.order(), context.pkg()), Objects.equals(context.order().getIsPostal(), 1),
                address, models, incoming);
        var snapshot = new ProcessingApplicationSnapshot(header, delivery, trim(dto.processingRequirements()), address, displayItems(context.order(), incoming));
        int revision = app == null ? 0 : app.getRevision();
        boolean unchanged = app != null && header.equals(previous)
                && Objects.equals(app.getDeliveryTime(), delivery)
                && Objects.equals(app.getPostalAddress(), address)
                && Objects.equals(app.getProcessingRequirements(), trim(dto.processingRequirements()))
                && sameValues(existing, incoming);
        if (dto.expectedRevision() > revision || (!unchanged && dto.expectedRevision() != revision)) throw conflict();
        if (unchanged) {
            documents.ensure(app, DesignDisplayFiles.packageCode(context.order(), context.pkg()), snapshot);
            return form(context, batchId, options);
        }

        if (app == null) {
            app = new ProcessingApplicationEntity();
            app.setOrderId(orderId);
            app.setPackageId(packageId);
            app.setStatus("DRAFT");
        }
        app.setRevision(revision + 1);
        app.setHeaderSnapshot(writeHeader(header));
        app.setProcessingRequirements(trim(dto.processingRequirements()));
        app.setPostalAddress(address);
        app.setDeliveryTime(delivery);
        if (app.getId() == null) {
            applications.insert(app);
        } else {
            // Explicit setters preserve the distinction between clearing a draft field and leaving it unchanged.
            int changed = applications.update(null, new LambdaUpdateWrapper<ProcessingApplicationEntity>()
                    .eq(ProcessingApplicationEntity::getId, app.getId()).eq(ProcessingApplicationEntity::getRevision, revision)
                    .eq(ProcessingApplicationEntity::getStatus, "DRAFT")
                    .set(ProcessingApplicationEntity::getRevision, app.getRevision())
                    .set(ProcessingApplicationEntity::getHeaderSnapshot, app.getHeaderSnapshot())
                    .set(ProcessingApplicationEntity::getDeliveryTime, app.getDeliveryTime())
                    .set(ProcessingApplicationEntity::getProcessingRequirements, app.getProcessingRequirements())
                    .set(ProcessingApplicationEntity::getPostalAddress, app.getPostalAddress()));
            if (changed != 1) throw conflict();
        }
        saveRows(app.getId(), existing, incoming);
        documents.ensure(app, DesignDisplayFiles.packageCode(context.order(), context.pkg()), snapshot);
        return form(new Context(context.order(), context.pkg(), context.batch(), app, false), batchId, options);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessingApplicationDocumentVO document(Long orderId, Long packageId, Long batchId, int expectedRevision) {
        var context = context(orderId, packageId, batchId, true);
        var app = requireApplication(context.order(), context.app(), context.pkg());
        if (Integer.valueOf(3).equals(qualifications.associatedType(context.order(), context.pkg()))) {
            if (expectedRevision != app.getRevision() || documents.current(app) == null) throw new BusinessException("数据包业务关联冲突");
            requireFreshDelivery(context.order(), app);
            return documents.view(context.order(), documents.current(app));
        }
        if (expectedRevision != app.getRevision()) throw conflict();
        if ("ARCHIVED".equals(app.getStatus())) return documents.view(context.order(), documents.current(app));
        if (!draftOpen(context, batchId)) {
            var existing = documents.current(app);
            if (existing != null) {
                requireCurrentHeader(context.order(), app, json, DesignDisplayFiles.packageCode(context.order(), context.pkg()), province(context.order(), applications));
                requireFreshDelivery(context.order(), app);
                return documents.view(context.order(), existing);
            }
            throw new BusinessException("当前订单或批次状态不允许生成新的加工申请单");
        }
        var snapshot = validatedSnapshot(context.order(), context.pkg(), app);
        refreshDelivery(context.order(), app);
        return documents.view(context.order(), documents.ensure(app, DesignDisplayFiles.packageCode(context.order(), context.pkg()), snapshot));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessingApplicationDocumentVO confirm(Long orderId, Long packageId, Long batchId, Long documentId, int expectedRevision) {
        var context = editableCurrentApplication(orderId, packageId, batchId, expectedRevision);
        var app = context.app();
        var doc = documents.current(app);
        if (doc == null || !Objects.equals(doc.getId(), documentId)) throw conflict();
        return documents.confirm(context.order(), doc);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessingApplicationDocumentVO revise(Long orderId, Long packageId, Long batchId, int expectedRevision, MultipartFile file) {
        var context = editableCurrentApplication(orderId, packageId, batchId, expectedRevision);
        var app = context.app();
        if (documents.current(app) == null) throw new BusinessException("请先生成当前版本的加工申请单");
        int nextRevision = expectedRevision + 1;
        int changed = applications.update(null, new LambdaUpdateWrapper<ProcessingApplicationEntity>()
                .eq(ProcessingApplicationEntity::getId, app.getId())
                .eq(ProcessingApplicationEntity::getRevision, expectedRevision)
                .eq(ProcessingApplicationEntity::getStatus, "DRAFT")
                .set(ProcessingApplicationEntity::getRevision, nextRevision));
        if (changed != 1) throw conflict();
        app.setRevision(nextRevision);
        var user = access.getCurrentUser();
        return documents.view(context.order(), documents.manual(app, file, user == null ? null : user.getRealName()));
    }

    private Context editableCurrentApplication(Long orderId, Long packageId, Long batchId, int expectedRevision) {
        if (!permitted(VIEW)) throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        var context = context(orderId, packageId, batchId, true);
        access.checkIsAssignedDesigner(context.order());
        qualifications.requireBranchAllowed(context.order(), context.pkg(), 2);
        if (!editable(context, batchId)) throw new BusinessException("当前订单、批次或申请状态不允许编辑");
        var app = requireApplication(context.order(), context.app(), context.pkg());
        if (app.getRevision() != expectedRevision) throw conflict();
        validatedSnapshot(context.order(), context.pkg(), app);
        requireFreshDelivery(context.order(), app);
        return context;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProcessingApplicationDocumentVO> history(Long orderId, Long packageId, Long batchId) {
        if (!permitted(VIEW)) throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        var context = context(orderId, packageId, batchId, false);
        return context.app() == null ? List.of() : documents.history(context.order(), context.app());
    }

    @Override
    @Transactional(readOnly = true)
    public void download(Long orderId, Long packageId, Long documentId, HttpServletResponse response) throws IOException {
        var context = context(orderId, packageId, null, false);
        var app = requireApplication(context.order(), context.app(), context.pkg());
        var doc = documents.exact(app, documentId);
        if (!context.historical() && "DRAFT".equals(app.getStatus()) && Objects.equals(doc.getRevision(), app.getRevision())) {
            requireCurrentHeader(context.order(), app, json, DesignDisplayFiles.packageCode(context.order(), context.pkg()), province(context.order(), applications));
            requireFreshDelivery(context.order(), app);
        }
        documents.download(context.order(), doc, response);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void archiveForCompletion(OrderMainEntity order, DesignPackageEntity pkg) {
        // Completion already holds the order lock and has selected the package scope in the same transaction.
        requireProcessingPackage(order, pkg);
        var app = requireApplication(order, application(order.getId(), pkg.getId(), true), pkg);
        if (!Objects.equals(order.getId(), app.getOrderId()) || !Objects.equals(order.getId(), pkg.getOrderId())) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_PACKAGE_NOT_FOUND);
        }
        if ("ARCHIVED".equals(app.getStatus())) {
            documents.current(app);
            return;
        }
        var doc = confirmedForCompletion(order, pkg, app);
        int changed = applications.update(null, new LambdaUpdateWrapper<ProcessingApplicationEntity>()
                .eq(ProcessingApplicationEntity::getId, app.getId()).eq(ProcessingApplicationEntity::getStatus, "DRAFT")
                .eq(ProcessingApplicationEntity::getRevision, doc.getRevision())
                .set(ProcessingApplicationEntity::getStatus, "ARCHIVED")
                .set(ProcessingApplicationEntity::getArchivedDocumentId, doc.getId())
                .set(ProcessingApplicationEntity::getArchivedAt, LocalDateTime.now(BUSINESS_ZONE)));
        if (changed != 1) throw conflict();
    }

    @Override
    public String completionIssue(OrderMainEntity order, DesignPackageEntity pkg) {
        try {
            requireProcessingPackage(order, pkg);
            var app = requireApplication(order, application(order.getId(), pkg.getId(), false), pkg);
            if ("ARCHIVED".equals(app.getStatus())) documents.current(app);
            else confirmedForCompletion(order, pkg, app);
            return null;
        } catch (BusinessException ex) {
            return ex.getMessage();
        }
    }

    private ProcessingApplicationDocumentEntity confirmedForCompletion(OrderMainEntity order, DesignPackageEntity pkg,
                                                                        ProcessingApplicationEntity app) {
        validatedSnapshot(order, pkg, app);
        requireFreshDelivery(order, app);
        var doc = documents.current(app);
        if (doc == null || doc.getConfirmedAt() == null) {
            throw new BusinessException("包 " + DesignDisplayFiles.packageCode(order, pkg) + "：请先确认当前版本的加工申请单");
        }
        return doc;
    }

    private Context context(Long orderId, Long packageId, Long batchId, boolean lock) {
        // Use the same order -> batch -> package -> application order as completion and deletion.
        var order = lock ? orders.selectByIdForUpdate(orderId) : orders.selectById(orderId);
        if (order == null) throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        access.checkOrderReadable(orderId);
        DesignPackageBatchEntity batch = null;
        if (batchId != null) {
            var batchQuery = new LambdaQueryWrapper<DesignPackageBatchEntity>()
                    .eq(DesignPackageBatchEntity::getOrderId, orderId).eq(DesignPackageBatchEntity::getId, batchId);
            if (lock) batchQuery.last("FOR UPDATE");
            batch = batches.selectOne(batchQuery);
            if (batch == null || "CANCELLED".equals(batch.getStatus())) throw new BusinessException("追加批次不存在或已取消");
        }
        var pkgQuery = new LambdaQueryWrapper<DesignPackageEntity>()
                .eq(DesignPackageEntity::getOrderId, orderId).eq(DesignPackageEntity::getId, packageId);
        if (lock) pkgQuery.last("FOR UPDATE");
        var pkg = packages.selectOne(pkgQuery);
        if (pkg == null || (batchId != null && !batchId.equals(pkg.getBatchId()))) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_PACKAGE_NOT_FOUND);
        }
        boolean historical = qualifications.isPrintCancellationHistory(order, pkg);
        if (historical && lock) throw new BusinessException("该包已取消本地打印，历史加工申请仅可查看");
        if (!historical && (!com.yigongbao.common.constant.PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery())
                || Integer.valueOf(1).equals(qualifications.associatedType(order, pkg)))) throw new BusinessException("该数据包不使用加工申请单");
        var app = application(orderId, packageId, lock);
        if (historical && app == null && !Integer.valueOf(2).equals(
                qualifications.associatedTypes(List.of(pkg), Set.of(packageId)).get(packageId))) {
            throw new BusinessException("该数据包没有历史加工资料");
        }
        return new Context(order, pkg, batch, app, historical);
    }

    private void requireProcessingPackage(OrderMainEntity order, DesignPackageEntity pkg) {
        if (!Objects.equals(order.getId(), pkg.getOrderId())) throw new BusinessException(ErrorCodeEnum.DESIGN_PACKAGE_NOT_FOUND);
        if (!Integer.valueOf(2).equals(qualifications.associatedType(order, pkg))) throw new BusinessException("该数据包不使用加工申请单");
    }

    private boolean editable(Context c, Long batchId) {
        return !c.historical() && !Integer.valueOf(3).equals(qualifications.associatedType(c.order(), c.pkg())) && permitted(EDIT) && c.order().getDesignerId() != null
                && Objects.equals(access.getCurrentUserId(), c.order().getDesignerId()) && draftOpen(c, batchId);
    }

    private boolean draftOpen(Context c, Long batchId) {
        var order = c.order();
        if (Integer.valueOf(1).equals(order.getIsClassicCase()) || !Integer.valueOf(2020).equals(order.getStatus())
                || (c.app() != null && !"DRAFT".equals(c.app().getStatus()))
                || !Objects.equals(c.pkg().getBatchId(), batchId)) return false;
        if (c.batch() != null && !List.of("UPLOADING", "PRINT_INFO_EDITING").contains(c.batch().getStatus())) return false;
        if (applications.packageIssued(c.pkg().getId())) return false;
        if (batchId == null && batches.selectCount(new LambdaQueryWrapper<DesignPackageBatchEntity>()
                .eq(DesignPackageBatchEntity::getOrderId, order.getId())
                .in(DesignPackageBatchEntity::getStatus, "UPLOADING", "PRINT_INFO_EDITING")
                .gt(DesignPackageBatchEntity::getSourceOrderStatus, 2020)) > 0) return false;
        return !cancellations.hasPendingCancelApply(order.getId());
    }

    static boolean permitted(String permission) {
        return StpUtil.getSession().get("permissions") instanceof Collection<?> values && values.contains(permission);
    }

    private ProcessingApplicationVO form(Context c, Long batchId, PrintInfoOptionsVO options) {
        var app = c.app();
        boolean saved = app != null;
        var packageModels = files(c.pkg().getId());
        List<Item> contents = saved ? items(app) : suggestedItems(c, packageModels);
        Header savedHeader = saved ? displayHeader(c.order(), readHeader(app, json)) : null;
        boolean frozen = c.historical() || saved && "ARCHIVED".equals(app.getStatus());
        Header shown = frozen ? savedHeader : header(c.order(), savedHeader);
        boolean needsConfirmation = saved && !frozen && !Objects.equals(shown, savedHeader);
        return new ProcessingApplicationVO(saved ? app.getId() : null, saved ? app.getRevision() : 0,
                saved ? app.getStatus() : "DRAFT", c.order().getId(), c.pkg().getId(), DesignDisplayFiles.packageCode(c.order(), c.pkg()),
                c.pkg().getBatchId(), shown, c.order().getIsPostal(),
                frozen ? app.getDeliveryTime() : c.order().getExpectedDeliveryDate(),
                saved ? app.getProcessingRequirements() : null, frozen ? app.getPostalAddress() : c.order().getPostalAddress(),
                MATERIALS, packageModels.stream().map(f -> new PackageFile(f.id(), DesignDisplayFiles.fileName(c.order(), f.fileName()), f.fileExt(), f.productionModel())).toList(),
                displayItems(c.order(), contents), editable(c, batchId),
                permitted(VIEW) && !needsConfirmation && (!saved || frozen || sameDelivery(c.order(), app)) ? documents.view(c.order(), documents.current(app)) : null, needsConfirmation,
                options.getProducts(), options.getMaterials(), options.getColorGroups(), null);
    }

    private ProcessingApplicationVO historicalProducts(Context c) {
        var products = legacyProducts.selectList(new LambdaQueryWrapper<DesignProductEntity>()
                .eq(DesignProductEntity::getOrderId, c.order().getId())
                .eq(DesignProductEntity::getPackageId, c.pkg().getId())
                .orderByAsc(DesignProductEntity::getSortOrder, DesignProductEntity::getId));
        var modelNames = new HashMap<Long, List<String>>();
        if (!products.isEmpty()) {
            var ownFiles = packageFiles.selectList(new LambdaQueryWrapper<DesignPackageFileEntity>()
                            .eq(DesignPackageFileEntity::getPackageId, c.pkg().getId())).stream()
                    .collect(Collectors.toMap(DesignPackageFileEntity::getId, Function.identity()));
            var links = legacyFiles.selectList(new LambdaQueryWrapper<DesignProductFileEntity>()
                    .in(DesignProductFileEntity::getDesignProductId, products.stream().map(DesignProductEntity::getId).toList())
                    .orderByAsc(DesignProductFileEntity::getSortOrder, DesignProductFileEntity::getId));
            for (var link : links) {
                var file = ownFiles.get(link.getPackageFileId());
                if (file == null) continue;
                String name = link.getPackageFileName();
                if (name == null || name.isBlank()) name = file.getFileName();
                if (name != null && !name.isBlank()) {
                    modelNames.computeIfAbsent(link.getDesignProductId(), ignored -> new ArrayList<>()).add(DesignDisplayFiles.fileName(c.order(), name));
                }
            }
        }
        var history = products.stream().map(product -> new HistoricalProduct(product.getId().toString(),
                product.getProductCategoryName(), product.getProductName(), product.getSpecName(), product.getMaterialName(),
                product.getColorName(), product.getQuantity(), modelNames.getOrDefault(product.getId(), List.of()))).toList();
        return new ProcessingApplicationVO(null, 0, null, c.order().getId(), c.pkg().getId(), DesignDisplayFiles.packageCode(c.order(), c.pkg()),
                c.pkg().getBatchId(), null, null, null, null, null, List.of(), List.of(), List.of(), false, null, false,
                List.of(), List.of(), List.of(), history);
    }

    private List<Item> suggestedItems(Context context, List<PackageFile> files) {
        if (!Integer.valueOf(2020).equals(context.order().getStatus()) || files.isEmpty()) return List.of();
        var products = legacyProducts.selectList(new LambdaQueryWrapper<DesignProductEntity>()
                .eq(DesignProductEntity::getPackageId, context.pkg().getId())
                .orderByAsc(DesignProductEntity::getSortOrder, DesignProductEntity::getId));
        if (products.isEmpty()) return List.of();
        var byProduct = legacyFiles.selectList(new LambdaQueryWrapper<DesignProductFileEntity>()
                        .in(DesignProductFileEntity::getDesignProductId, products.stream().map(DesignProductEntity::getId).toList())
                        .orderByAsc(DesignProductFileEntity::getSortOrder, DesignProductFileEntity::getId)).stream()
                .collect(Collectors.groupingBy(DesignProductFileEntity::getDesignProductId));
        var models = files.stream().filter(PackageFile::productionModel).collect(Collectors.toMap(PackageFile::id, Function.identity()));
        var suggestions = new ArrayList<Item>();
        for (var product : products) {
            var material = MATERIALS.stream().filter(m -> m.name().equals(product.getMaterialName())
                    || m.name().equals(Objects.toString(product.getColorName(), "") + product.getMaterialName())).findFirst().orElse(null);
            for (var link : byProduct.getOrDefault(product.getId(), List.of())) {
                var file = models.get(link.getPackageFileId());
                if (file != null) suggestions.add(new Item(null, file.id(), file.fileName(),
                        material == null ? null : material.code(), material == null ? null : material.name(),
                        product.getQuantity(), null));
            }
        }
        return suggestions;
    }

    private static Header displayHeader(OrderMainEntity order, Header saved) {
        if (saved.orderCode() == null || !(saved.orderCode().equals(order.getOrderCode())
                || saved.orderCode().equals(order.getPublicOrderCode()))) {
            throw new BusinessException("加工申请单表头编号与所属订单不符");
        }
        return new Header(order.getPublicOrderCode(), saved.orgName(), saved.areaName(), saved.operatorName(),
                saved.orderDate(), saved.hospitalName(), saved.operatorPhone(), saved.productName(),
                saved.preparerName(), saved.preparedDate(), saved.isUrgent());
    }

    private static List<Item> displayItems(OrderMainEntity order, List<Item> items) {
        return items.stream().map(item -> new Item(item.id(), item.packageFileId(), DesignDisplayFiles.fileName(order, item.fileName()),
                item.materialCode(), item.materialName(), item.quantity(), item.remark(), item.groupKey(), item.productCategory(),
                item.productCategoryName(), item.productId(), item.productName(), item.specId(), item.specName(),
                item.colorCode(), item.colorName())).toList();
    }

    private Header header(OrderMainEntity order, Header previous) {
        String province = province(order, applications);
        if (previous != null) return fromOrder(order, previous, province);
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        var user = access.getCurrentUser();
        return fromOrder(order, today, user == null ? null : user.getRealName(), today, province);
    }

    private static Header fromOrder(OrderMainEntity order, Header previous, String province) {
        return fromOrder(order, previous.orderDate(), previous.preparerName(), previous.preparedDate(), province);
    }

    private static Header fromOrder(OrderMainEntity order, LocalDate orderDate, String preparer, LocalDate preparedDate, String province) {
        return new Header(order.getPublicOrderCode(), order.getOrgName(), province, order.getOperatorName(),
                orderDate, order.getHospitalName(), order.getOperatorPhone(), order.getPatientName(), preparer, preparedDate, order.getIsUrgent());
    }

    private ProcessingApplicationEntity application(Long orderId, Long packageId, boolean lock) {
        var query = new LambdaQueryWrapper<ProcessingApplicationEntity>().eq(ProcessingApplicationEntity::getOrderId, orderId)
                .eq(ProcessingApplicationEntity::getPackageId, packageId);
        if (lock) query.last("FOR UPDATE");
        return applications.selectOne(query);
    }

    private List<PackageFile> files(Long packageId) {
        Set<String> auxiliary = formats.auxiliaryExtensions();
        return packageFiles.selectList(new LambdaQueryWrapper<DesignPackageFileEntity>()
                        .eq(DesignPackageFileEntity::getPackageId, packageId)
                        .orderByAsc(DesignPackageFileEntity::getSortOrder, DesignPackageFileEntity::getId)).stream()
                .map(file -> toPackageFile(file, auxiliary))
                .toList();
    }

    static PackageFile toPackageFile(DesignPackageFileEntity file, Set<String> auxiliary) {
        String ext = file.getFileExt();
        return new PackageFile(file.getId(), file.getFileName(), ext,
                ext != null && !ext.isBlank() && !auxiliary.contains(ProcessingModelFormats.withDot(ext)));
    }

    private List<Item> items(ProcessingApplicationEntity app) {
        if (app == null) return List.of();
        return rows.selectList(new LambdaQueryWrapper<ProcessingApplicationItemEntity>()
                        .eq(ProcessingApplicationItemEntity::getApplicationId, app.getId())
                        .orderByAsc(ProcessingApplicationItemEntity::getSortOrder, ProcessingApplicationItemEntity::getId)).stream()
                .map(ProcessingApplicationServiceImpl::toItem).toList();
    }

    static Item toItem(ProcessingApplicationItemEntity row) {
        return new Item(row.getId(), row.getPackageFileId(), row.getFileName(), row.getMaterialCode(),
                row.getMaterialName(), row.getQuantity(), row.getRemark(), row.getGroupKey(), row.getProductCategory(), row.getProductCategoryName(),
                row.getProductId(), row.getProductName(), row.getSpecId(), row.getSpecName(), row.getColorCode(), row.getColorName());
    }

    private static List<Item> normalize(List<ProcessingApplicationSaveDTO.Item> request, List<PackageFile> files,
                                        List<Item> existing, PrintInfoOptionsVO options) {
        Map<Long,PackageFile> byId = files.stream().collect(Collectors.toMap(PackageFile::id, Function.identity()));
        Set<Long> ownRows = existing.stream().map(Item::id).collect(Collectors.toSet());
        List<Item> result = new ArrayList<>();
        for (var line : request) {
            if (line == null || (line.id() != null && !ownRows.remove(line.id()))) throw new BusinessException("无效或重复的加工申请行 ID");
            PackageFile file = byId.get(line.packageFileId());
            if (line.packageFileId() != null && (file == null || !file.productionModel())) throw new BusinessException("请选择本包内的生产模型");
            String material = trim(line.materialCode());
            var old = existing.stream().filter(item -> item.id() != null && item.id().equals(line.id())).findFirst().orElse(null);
            if (line.quantity() != null && (line.quantity() <= 0 || line.quantity() > 99)) throw new BusinessException("数量须为 1–99 的整数");
            result.add(catalogItem(line, file, material, old, options));
        }
        validateGroups(result);
        return result;
    }

    static void validateGroups(List<Item> items) {
        Map<String, Item> firstRows = new HashMap<>();
        Map<String, Set<Long>> models = new HashMap<>();
        for (var row : items) {
            if (row.groupKey() == null) continue;
            var first = firstRows.putIfAbsent(row.groupKey(), row);
            if (first != null && (!Objects.equals(first.productCategory(), row.productCategory())
                    || !Objects.equals(first.productId(), row.productId())
                    || !Objects.equals(first.materialCode(), row.materialCode()) || !Objects.equals(first.colorCode(), row.colorCode()))) {
                throw new BusinessException("同一产品卡中的分类、产品、材质和颜色须一致");
            }
            if (row.packageFileId() != null && !models.computeIfAbsent(row.groupKey(), k -> new HashSet<>()).add(row.packageFileId())) {
                throw new BusinessException("同一产品卡不能重复选择模型");
            }
        }
    }

    static Item catalogItem(ProcessingApplicationSaveDTO.Item row, PackageFile file, String material,
                            Item old, PrintInfoOptionsVO options) {
        String category = trim(row.productCategory());
        String color = trim(row.colorCode());
        String fileName = file == null ? null : file.fileName();
        String group = trim(row.groupKey());
        boolean sameProduct = old != null && Objects.equals(old.productCategory(), category)
                && Objects.equals(old.productId(), row.productId());
        if (sameProduct && Objects.equals(old.materialCode(), material)
                && Objects.equals(old.colorCode(), color)) {
            return new Item(row.id(), row.packageFileId(), fileName, material, old.materialName(), row.quantity(),
                    null, group, category, old.productCategoryName(), row.productId(), old.productName(),
                    old.specId(), old.specName(), color, old.colorName());
        }
        boolean hasCatalogSelection = category != null || row.productId() != null || color != null;
        if (!hasCatalogSelection && (material == null || MATERIAL_NAMES.containsKey(material))) {
            return new Item(row.id(), row.packageFileId(), fileName, material, material == null ? null : MATERIAL_NAMES.get(material),
                    row.quantity(), null, group, null, null, null, null, null, null, null, null);
        }
        var products = options.getProducts();
        String categoryName = category == null ? null : products.stream().filter(p -> category.equals(p.getCategory()))
                .findFirst().orElseThrow(() -> new BusinessException("无效的产品分类")).getCategoryName();
        var product = row.productId() == null ? null : products.stream()
                .filter(p -> row.productId().equals(p.getId()) && Objects.equals(p.getCategory(), category))
                .findFirst().orElseThrow(() -> new BusinessException("请选择所属分类的有效产品"));
        String materialName = material == null ? null : options.getMaterials().stream().filter(m -> material.equals(m.getCode()))
                .findFirst().orElseThrow(() -> new BusinessException("无效的材质选项")).getName();
        String colorName = color == null ? null : options.getColorGroups().stream()
                .filter(g -> g.getCategoryCode() == null || Objects.equals(category, g.getCategoryCode()))
                .flatMap(g -> g.getColors().stream()).filter(c -> color.equals(c.getCode())).findFirst()
                .orElseThrow(() -> new BusinessException("请选择所属分类的有效颜色")).getName();
        if (!allowedCombination(materialName, colorName)) throw new BusinessException("仅支持白色树脂、透明树脂和白色PLA");
        return new Item(row.id(), row.packageFileId(), fileName, material, materialName, row.quantity(), null,
                group, category, categoryName, row.productId(), product == null ? null : product.getProductName(),
                sameProduct ? old.specId() : null, sameProduct ? old.specName() : null, color, colorName);
    }

    static boolean allowedCombination(String material, String color) {
        boolean white = color == null || "白".equals(color.strip()) || "白色".equals(color.strip());
        boolean clear = color != null && ("透明".equals(color.strip()) || "透明色".equals(color.strip()));
        if (!white && !clear) return false;
        if (material == null) return true;
        return switch (material.strip().toUpperCase(Locale.ROOT)) {
            case "树脂", "光敏树脂" -> true;
            case "PLA" -> white;
            default -> false;
        };
    }

    private static boolean sameValues(List<Item> existing, List<Item> incoming) {
        if (existing.size() != incoming.size()) return false;
        for (int i = 0; i < existing.size(); i++) {
            var old = existing.get(i);
            var line = incoming.get(i);
            if ((line.id() != null && !line.id().equals(old.id())) || !Objects.equals(line.packageFileId(), old.packageFileId())
                    || !Objects.equals(line.materialCode(), old.materialCode()) || !Objects.equals(line.quantity(), old.quantity())
                    || !Objects.equals(line.groupKey(), old.groupKey()) || !Objects.equals(line.productCategory(), old.productCategory())
                    || !Objects.equals(line.productId(), old.productId()) || !Objects.equals(line.specId(), old.specId())
                    || !Objects.equals(line.colorCode(), old.colorCode()) || !Objects.equals(line.remark(), old.remark()) || !Objects.equals(line.fileName(), old.fileName())) return false;
        }
        return true;
    }

    private void saveRows(Long appId, List<Item> original, List<Item> desired) {
        Set<Long> keep = desired.stream().map(Item::id).filter(Objects::nonNull).collect(Collectors.toSet());
        for (var old : original) if (!keep.contains(old.id())) rows.deleteById(old.id());
        for (int i = 0; i < desired.size(); i++) {
            var line = desired.get(i);
            if (line.id() == null) {
                var row = new ProcessingApplicationItemEntity();
                row.setApplicationId(appId);
                row.setSortOrder(i + 1);
                row.setPackageFileId(line.packageFileId());
                row.setFileName(line.fileName());
                row.setMaterialCode(line.materialCode());
                row.setMaterialName(line.materialName());
                row.setQuantity(line.quantity());
                row.setRemark(line.remark());
                row.setGroupKey(line.groupKey());
                row.setProductCategory(line.productCategory());
                row.setProductCategoryName(line.productCategoryName());
                row.setProductId(line.productId());
                row.setProductName(line.productName());
                row.setSpecId(line.specId());
                row.setSpecName(line.specName());
                row.setColorCode(line.colorCode());
                row.setColorName(line.colorName());
                rows.insert(row);
            } else {
                rows.update(null, new LambdaUpdateWrapper<ProcessingApplicationItemEntity>()
                        .eq(ProcessingApplicationItemEntity::getApplicationId, appId).eq(ProcessingApplicationItemEntity::getId, line.id())
                        .set(ProcessingApplicationItemEntity::getSortOrder, i + 1)
                        .set(ProcessingApplicationItemEntity::getPackageFileId, line.packageFileId())
                        .set(ProcessingApplicationItemEntity::getFileName, line.fileName())
                        .set(ProcessingApplicationItemEntity::getMaterialCode, line.materialCode())
                        .set(ProcessingApplicationItemEntity::getMaterialName, line.materialName())
                        .set(ProcessingApplicationItemEntity::getQuantity, line.quantity())
                        .set(ProcessingApplicationItemEntity::getGroupKey, line.groupKey())
                        .set(ProcessingApplicationItemEntity::getProductCategory, line.productCategory())
                        .set(ProcessingApplicationItemEntity::getProductCategoryName, line.productCategoryName())
                        .set(ProcessingApplicationItemEntity::getProductId, line.productId())
                        .set(ProcessingApplicationItemEntity::getProductName, line.productName())
                        .set(ProcessingApplicationItemEntity::getSpecId, line.specId())
                        .set(ProcessingApplicationItemEntity::getSpecName, line.specName())
                        .set(ProcessingApplicationItemEntity::getColorCode, line.colorCode())
                        .set(ProcessingApplicationItemEntity::getColorName, line.colorName())
                        .set(ProcessingApplicationItemEntity::getRemark, line.remark()));
            }
        }
    }

    private static ProcessingApplicationEntity requireApplication(OrderMainEntity order, ProcessingApplicationEntity app, DesignPackageEntity pkg) {
        if (app == null) throw new BusinessException("包 " + DesignDisplayFiles.packageCode(order, pkg) + "：请先填写并保存加工申请单");
        return app;
    }

    private ProcessingApplicationSnapshot validatedSnapshot(OrderMainEntity order, DesignPackageEntity pkg, ProcessingApplicationEntity app) {
        Header current = requireCurrentHeader(order, app, json, DesignDisplayFiles.packageCode(order, pkg), province(order, applications));
        List<Item> items = items(app);
        boolean archived = "ARCHIVED".equals(app.getStatus());
        var delivery = archived ? app.getDeliveryTime() : order.getExpectedDeliveryDate();
        var address = archived ? app.getPostalAddress() : order.getPostalAddress();
        if (!archived) validateComplete(DesignDisplayFiles.packageCode(order, pkg), Objects.equals(order.getIsPostal(), 1),
                address, files(pkg.getId()), items);
        return new ProcessingApplicationSnapshot(current, delivery, app.getProcessingRequirements(), address, displayItems(order, items));
    }

    private static boolean sameDelivery(OrderMainEntity order, ProcessingApplicationEntity app) {
        return Objects.equals(order.getExpectedDeliveryDate(), app.getDeliveryTime())
                && Objects.equals(order.getPostalAddress(), app.getPostalAddress());
    }

    private static void requireFreshDelivery(OrderMainEntity order, ProcessingApplicationEntity app) {
        if (!"ARCHIVED".equals(app.getStatus()) && !sameDelivery(order, app))
            throw new BusinessException("订单交付信息已变化，请刷新并重新生成加工申请单");
    }

    private void refreshDelivery(OrderMainEntity order, ProcessingApplicationEntity app) {
        if (sameDelivery(order, app)) return;
        int previous = app.getRevision();
        int changed = applications.update(null, new LambdaUpdateWrapper<ProcessingApplicationEntity>()
                .eq(ProcessingApplicationEntity::getId, app.getId())
                .eq(ProcessingApplicationEntity::getStatus, "DRAFT")
                .eq(ProcessingApplicationEntity::getRevision, previous)
                .set(ProcessingApplicationEntity::getRevision, previous + 1)
                .set(ProcessingApplicationEntity::getDeliveryTime, order.getExpectedDeliveryDate())
                .set(ProcessingApplicationEntity::getPostalAddress, order.getPostalAddress()));
        if (changed != 1) throw conflict();
        app.setRevision(previous + 1);
        app.setDeliveryTime(order.getExpectedDeliveryDate());
        app.setPostalAddress(order.getPostalAddress());
    }

    static void validateComplete(String code, boolean postal, String address, List<PackageFile> files, List<Item> items) {
        String prefix = "包 " + code + "：";
        if (postal && trim(address) == null) throw new BusinessException(prefix + "请先在订单中填写邮寄地址");
        if (items.isEmpty()) throw new BusinessException(prefix + "请填写加工明细");
        Set<Long> modelIds = files.stream().filter(PackageFile::productionModel)
                .map(PackageFile::id).collect(Collectors.toSet());
        long quantity = 0;
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            String at = prefix + "第 " + (i + 1) + " 行，";
            if (!modelIds.contains(item.packageFileId())) throw new BusinessException(at + "请选择本包内的生产模型");
            boolean legacyMaterial = item.productCategory() == null && item.productId() == null
                    && item.specId() == null && item.colorCode() == null
                    && item.materialCode() != null && MATERIAL_NAMES.containsKey(item.materialCode());
            if (!legacyMaterial) {
                if (item.productCategory() == null || item.productId() == null)
                    throw new BusinessException(at + "请选择产品分类和产品");
                if (item.materialCode() == null || item.colorCode() == null || item.materialName() == null
                        || item.colorName() == null || !allowedCombination(item.materialName(), item.colorName()))
                    throw new BusinessException(at + "请选择有效的加工材质和颜色");
            }
            if (item.quantity() == null || item.quantity() <= 0) throw new BusinessException(at + "数量须为正整数");
            quantity += item.quantity();
        }
        if (quantity > 99) throw new BusinessException(prefix + "合计超过 99 件，请拆分数据包");
    }

    static String province(OrderMainEntity order, ProcessingApplicationMapper applications) {
        if (order.getHospitalId() == null && order.getAreaId() == null) return null;
        return applications.hospitalProvince(order.getHospitalId(), order.getAreaId());
    }

    static Header requireCurrentHeader(OrderMainEntity order, ProcessingApplicationEntity app, ObjectMapper json, String packageCode, String province) {
        Header saved = displayHeader(order, readHeader(app, json));
        if ("DRAFT".equals(app.getStatus()) && !saved.equals(fromOrder(order, saved, province))) throw headerChanged(packageCode);
        return saved;
    }

    private static BusinessException headerChanged(String packageCode) {
        return new BusinessException("包 " + packageCode + "：主单表头已变化，请刷新并确认后保存加工申请单");
    }

    private static Header readHeader(ProcessingApplicationEntity app, ObjectMapper json) {
        try {
            Header header = json.readValue(app.getHeaderSnapshot(), Header.class);
            if (header == null) throw new BusinessException("加工申请单缺少表头");
            return header;
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new BusinessException("加工申请单表头读取失败", e);
        }
    }

    private String writeHeader(Header header) {
        try {
            return json.writeValueAsString(header);
        } catch (JsonProcessingException e) {
            throw new BusinessException("加工申请单表头保存失败", e);
        }
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BusinessException conflict() {
        return new BusinessException("加工申请单版本已变化，请刷新后重试");
    }
}
