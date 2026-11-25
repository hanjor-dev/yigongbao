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
import com.yigongbao.module.design.helper.ProcessingApplicationSnapshot;
import com.yigongbao.module.design.helper.ProcessingOrderRules;
import com.yigongbao.module.design.mapper.*;
import com.yigongbao.module.design.service.ProcessingApplicationService;
import com.yigongbao.module.design.vo.ProcessingApplicationDocumentVO;
import com.yigongbao.module.design.vo.ProcessingApplicationVO;
import com.yigongbao.module.design.vo.ProcessingApplicationVO.*;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.order.service.OrderCancelApplyService;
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
    // Formats accepted as print models or printer jobs. Auxiliary files allowed by a site's archive configuration
    // remain visible in the file list, but do not require a processing line.
    private static final Set<String> PRODUCTION_FORMATS = Set.of("stl", "obj", "ply", "3mf", "gcode", "ctb", "cbddlp");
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

    private record Context(OrderMainEntity order, DesignPackageEntity pkg, DesignPackageBatchEntity batch,
                           ProcessingApplicationEntity app) {}

    @Override
    @Transactional(readOnly = true)
    public ProcessingApplicationVO get(Long orderId, Long packageId, Long batchId) {
        if (!permitted(EDIT) && !permitted(VIEW)) throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        var context = context(orderId, packageId, batchId, false);
        return form(context, batchId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessingApplicationVO saveDraft(Long orderId, Long packageId, Long batchId, ProcessingApplicationSaveDTO dto) {
        var context = context(orderId, packageId, batchId, true);
        access.checkIsAssignedDesigner(context.order());
        if (!editable(context, batchId)) throw new BusinessException("当前订单、批次或申请状态不允许编辑");
        if (dto.expectedRevision() == null || dto.expectedRevision() < 0 || dto.items() == null || dto.items().size() > 99) {
            throw new BusinessException("申请版本或明细数量无效");
        }
        var app = context.app();
        var existing = items(app);
        List<Item> incoming = normalize(dto.items(), files(packageId), existing);
        Header previous = app == null ? null : readHeader(app);
        Header header = header(context.order(), previous);
        int revision = app == null ? 0 : app.getRevision();
        boolean unchanged = app != null && header.equals(previous)
                && Objects.equals(app.getDeliveryTime(), dto.deliveryTime())
                && Objects.equals(app.getPostalAddress(), trim(dto.postalAddress()))
                && Objects.equals(app.getProcessingRequirements(), trim(dto.processingRequirements()))
                && sameValues(existing, incoming);
        if (dto.expectedRevision() > revision || (!unchanged && dto.expectedRevision() != revision)) throw conflict();
        if (unchanged) return form(context, batchId);

        if (app == null) {
            app = new ProcessingApplicationEntity();
            app.setOrderId(orderId);
            app.setPackageId(packageId);
            app.setStatus("DRAFT");
        }
        app.setRevision(revision + 1);
        app.setHeaderSnapshot(writeHeader(header));
        app.setProcessingRequirements(trim(dto.processingRequirements()));
        app.setPostalAddress(trim(dto.postalAddress()));
        app.setDeliveryTime(dto.deliveryTime());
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
        return form(new Context(context.order(), context.pkg(), context.batch(), app), batchId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProcessingApplicationDocumentVO document(Long orderId, Long packageId, Long batchId, int expectedRevision) {
        var context = context(orderId, packageId, batchId, true);
        var app = requireApplication(context.app(), context.pkg());
        if (expectedRevision != app.getRevision()) throw conflict();
        if ("ARCHIVED".equals(app.getStatus())) return documents.view(documents.current(app));
        if (!draftOpen(context, batchId)) {
            var existing = documents.current(app);
            if (existing != null) return documents.view(existing);
            throw new BusinessException("当前订单或批次状态不允许生成新的加工申请单");
        }
        var snapshot = validatedSnapshot(context.order(), context.pkg(), app);
        return documents.view(documents.ensure(app, context.pkg().getPackageCode(), snapshot));
    }

    @Override
    @Transactional(readOnly = true)
    public void download(Long orderId, Long packageId, Long documentId, HttpServletResponse response) throws IOException {
        var context = context(orderId, packageId, null, false);
        var app = requireApplication(context.app(), context.pkg());
        documents.download(documents.exact(app, documentId), response);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void archiveForCompletion(OrderMainEntity order, DesignPackageEntity pkg) {
        // Completion already holds the order lock and has selected the package scope in the same transaction.
        var app = requireApplication(application(pkg.getId(), true), pkg);
        if (!Objects.equals(order.getId(), app.getOrderId()) || !Objects.equals(order.getId(), pkg.getOrderId())) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_PACKAGE_NOT_FOUND);
        }
        if ("ARCHIVED".equals(app.getStatus())) {
            documents.current(app);
            return;
        }
        var snapshot = validatedSnapshot(order, pkg, app);
        var doc = documents.ensure(app, pkg.getPackageCode(), snapshot);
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
            var app = requireApplication(application(pkg.getId(), false), pkg);
            validatedSnapshot(order, pkg, app);
            return null;
        } catch (BusinessException ex) {
            return ex.getMessage();
        }
    }

    private Context context(Long orderId, Long packageId, Long batchId, boolean lock) {
        // Use the same order -> batch -> package -> application order as completion and deletion.
        var order = lock ? orders.selectByIdForUpdate(orderId) : orders.selectById(orderId);
        if (order == null) throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        access.checkOrderReadable(orderId);
        if (!ProcessingOrderRules.applies(order)) {
            throw new BusinessException("该订单不使用加工申请单");
        }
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
        return new Context(order, pkg, batch, application(packageId, lock));
    }

    private boolean editable(Context c, Long batchId) {
        return permitted(EDIT) && c.order().getDesignerId() != null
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

    private static boolean permitted(String permission) {
        return StpUtil.getSession().get("permissions") instanceof Collection<?> values && values.contains(permission);
    }

    private ProcessingApplicationVO form(Context c, Long batchId) {
        var app = c.app();
        boolean saved = app != null;
        var packageModels = files(c.pkg().getId());
        List<Item> contents = saved ? items(app) : suggestedItems(c, packageModels);
        return new ProcessingApplicationVO(saved ? app.getId() : null, saved ? app.getRevision() : 0,
                saved ? app.getStatus() : "DRAFT", c.order().getId(), c.pkg().getId(), c.pkg().getPackageCode(),
                c.pkg().getBatchId(), saved ? readHeader(app) : header(c.order(), null),
                saved ? app.getDeliveryTime() : c.order().getExpectedDeliveryDate(),
                saved ? app.getProcessingRequirements() : null, saved ? app.getPostalAddress() : c.order().getPostalAddress(),
                MATERIALS, packageModels, contents, editable(c, batchId),
                permitted(VIEW) ? documents.view(documents.current(app)) : null);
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

    private Header header(OrderMainEntity order, Header previous) {
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        var user = previous == null ? access.getCurrentUser() : null;
        return new Header(order.getPublicOrderCode(), order.getOrgName(), order.getAreaName(), order.getOperatorName(),
                previous == null ? today : previous.orderDate(), order.getHospitalName(), order.getOperatorPhone(),
                order.getPatientName(), previous == null ? (user == null ? null : user.getRealName()) : previous.preparerName(),
                previous == null ? today : previous.preparedDate());
    }

    private ProcessingApplicationEntity application(Long packageId, boolean lock) {
        var query = new LambdaQueryWrapper<ProcessingApplicationEntity>().eq(ProcessingApplicationEntity::getPackageId, packageId);
        if (lock) query.last("FOR UPDATE");
        return applications.selectOne(query);
    }

    private List<PackageFile> files(Long packageId) {
        return packageFiles.selectList(new LambdaQueryWrapper<DesignPackageFileEntity>()
                        .eq(DesignPackageFileEntity::getPackageId, packageId)
                        .orderByAsc(DesignPackageFileEntity::getSortOrder, DesignPackageFileEntity::getId)).stream()
                .map(ProcessingApplicationServiceImpl::toPackageFile)
                .toList();
    }

    static PackageFile toPackageFile(DesignPackageFileEntity file) {
        String ext = file.getFileExt();
        return new PackageFile(file.getId(), file.getFileName(), ext,
                ext != null && PRODUCTION_FORMATS.contains(ext.replaceFirst("^\\.", "").toLowerCase(Locale.ROOT)));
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
                row.getMaterialName(), row.getQuantity(), row.getRemark());
    }

    private static List<Item> normalize(List<ProcessingApplicationSaveDTO.Item> request, List<PackageFile> files,
                                        List<Item> existing) {
        Map<Long,PackageFile> byId = files.stream().collect(Collectors.toMap(PackageFile::id, Function.identity()));
        Set<Long> ownRows = existing.stream().map(Item::id).collect(Collectors.toSet());
        List<Item> result = new ArrayList<>();
        for (var line : request) {
            if (line == null || (line.id() != null && !ownRows.remove(line.id()))) throw new BusinessException("无效或重复的加工申请行 ID");
            PackageFile file = byId.get(line.packageFileId());
            if (line.packageFileId() != null && (file == null || !file.productionModel())) throw new BusinessException("请选择本包内的生产模型");
            String material = trim(line.materialCode());
            if (material != null && !MATERIAL_NAMES.containsKey(material)) throw new BusinessException("无效的材质选项");
            if (line.quantity() != null && (line.quantity() <= 0 || line.quantity() > 99)) throw new BusinessException("数量须为 1–99 的整数");
            result.add(new Item(line.id(), line.packageFileId(), file == null ? null : file.fileName(), material,
                    material == null ? null : MATERIAL_NAMES.get(material), line.quantity(), trim(line.remark())));
        }
        return result;
    }

    private static boolean sameValues(List<Item> existing, List<Item> incoming) {
        if (existing.size() != incoming.size()) return false;
        for (int i = 0; i < existing.size(); i++) {
            var old = existing.get(i);
            var line = incoming.get(i);
            if ((line.id() != null && !line.id().equals(old.id())) || !Objects.equals(line.packageFileId(), old.packageFileId())
                    || !Objects.equals(line.materialCode(), old.materialCode()) || !Objects.equals(line.quantity(), old.quantity())
                    || !Objects.equals(line.remark(), old.remark()) || !Objects.equals(line.fileName(), old.fileName())) return false;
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
                        .set(ProcessingApplicationItemEntity::getRemark, line.remark()));
            }
        }
    }

    private static ProcessingApplicationEntity requireApplication(ProcessingApplicationEntity app, DesignPackageEntity pkg) {
        if (app == null) throw new BusinessException("包 " + pkg.getPackageCode() + "：请先填写并保存加工申请单");
        return app;
    }

    private ProcessingApplicationSnapshot validatedSnapshot(OrderMainEntity order, DesignPackageEntity pkg, ProcessingApplicationEntity app) {
        List<Item> items = items(app);
        validateComplete(pkg.getPackageCode(), Integer.valueOf(1).equals(order.getIsPostal()), app.getDeliveryTime(),
                app.getPostalAddress(), files(pkg.getId()), items);
        return new ProcessingApplicationSnapshot(readHeader(app), app.getDeliveryTime(), app.getProcessingRequirements(), app.getPostalAddress(), items);
    }

    static void validateComplete(String code, boolean postal, LocalDateTime delivery, String address, List<PackageFile> files, List<Item> items) {
        String prefix = "包 " + code + "：";
        if (delivery == null) throw new BusinessException(prefix + "请填写交付时间");
        if (postal && trim(address) == null) throw new BusinessException(prefix + "请填写邮寄地址");
        if (items.isEmpty()) throw new BusinessException(prefix + "请填写加工明细");
        Map<Long,PackageFile> models = files.stream().filter(PackageFile::productionModel)
                .collect(Collectors.toMap(PackageFile::id, Function.identity()));
        Set<Long> covered = new HashSet<>();
        long quantity = 0;
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            String at = prefix + "第 " + (i + 1) + " 行，";
            if (!models.containsKey(item.packageFileId())) throw new BusinessException(at + "请选择本包内的生产模型");
            if (item.materialCode() == null || !MATERIAL_NAMES.containsKey(item.materialCode())) throw new BusinessException(at + "请选择材质");
            if (item.quantity() == null || item.quantity() <= 0) throw new BusinessException(at + "数量须为正整数");
            covered.add(item.packageFileId());
            quantity += item.quantity();
        }
        if (quantity > 99) throw new BusinessException(prefix + "合计超过 99 件，请拆分数据包");
        for (var file : files) {
            if (file.productionModel() && !covered.contains(file.id())) {
                throw new BusinessException(prefix + "模型 " + file.fileName() + " 未填写加工明细");
            }
        }
    }

    private Header readHeader(ProcessingApplicationEntity app) {
        try {
            return json.readValue(app.getHeaderSnapshot(), Header.class);
        } catch (JsonProcessingException e) {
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
