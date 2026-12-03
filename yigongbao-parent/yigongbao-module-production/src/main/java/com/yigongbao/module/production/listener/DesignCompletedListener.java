package com.yigongbao.module.production.listener;

import com.yigongbao.module.design.helper.DesignDisplayFiles;
import cn.hutool.core.collection.CollUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.constant.PhysicalDeliveryConstants;
import java.util.Objects;
import com.yigongbao.module.design.mapper.ProcessingApplicationMapper;
import com.yigongbao.module.design.mapper.ProcessingApplicationItemMapper;
import com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationItemEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.common.event.DesignCompletedEvent;
import com.yigongbao.common.event.ProductionCardsCreatedEvent;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.design.mapper.DesignProductFileMapper;
import com.yigongbao.module.design.mapper.DesignProductMapper;
import com.yigongbao.module.design.entity.DesignProductEntity;
import com.yigongbao.module.design.entity.DesignProductFileEntity;
import com.yigongbao.module.basic.product.mapper.ProductMapper;
import com.yigongbao.module.basic.product.entity.ProductEntity;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.constants.ProductionConstants;
import com.yigongbao.module.production.enums.ProcessStatusEnum;
import com.yigongbao.module.production.enums.ProcessTypeEnum;
import com.yigongbao.module.production.enums.ProductStatusEnum;
import com.yigongbao.module.production.process.entity.ProductionProcessEntity;
import com.yigongbao.module.production.process.mapper.ProductionProcessMapper;
import com.yigongbao.module.production.product.entity.ProductionProductEntity;
import com.yigongbao.module.production.product.mapper.ProductionProductMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductModelMapper;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 设计完成事件监听器
 * 自动为订单的所有数据包创建生产流转卡
 *
 * @author hanjor
 * @date 2026-06-03
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DesignCompletedListener {

    private final OrderMainMapper orderMainMapper;
    private final DesignPackageMapper designPackageMapper;
    private final DesignProductMapper designProductMapper;
    private final DesignProductFileMapper designProductFileMapper;
    private final ProductMapper basicProductMapper;
    private final ProcessingApplicationMapper applicationMapper;
    private final ProcessingApplicationItemMapper applicationItemMapper;
    private final ProcessingApplicationDocumentMapper applicationDocumentMapper;
    private final ProductionRecordMapper recordMapper;
    private final ProductionProductMapper productMapper;
    private final ProductionProductModelMapper productModelMapper;
    private final ProductionProcessMapper processMapper;
    private final CodeGeneratorService codeGeneratorService;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 监听设计完成事件，为订单下每个数据包创建流转卡、产品记录和工序记录
     *
     * @param event 设计完成事件
     */
    @EventListener
    @Transactional(rollbackFor = Exception.class)
    public void onDesignCompleted(DesignCompletedEvent event) {
        Long orderId = event.getOrderId();

        // 与设计交接和路线修改共用主单锁，重放按相同顺序锁定本次数据包。
        OrderMainEntity order = orderMainMapper.selectByIdForUpdate(orderId);
        if (order == null) {
            log.warn("订单不存在，跳过流转卡创建: orderId={}", orderId);
            return;
        }

        log.info("监听到设计完成事件: orderId={}, orderCode={}, orderType={}",
            orderId, order.getOrderCode(), order.getOrderType());

        // 普通完成设计事件 packageIds=null 表示订单级全量处理；追加批次事件必须显式携带非空包集合。
        if (event.getPackageIds() != null && event.getPackageIds().isEmpty()) {
            log.warn("追加设计完成事件未携带数据包，跳过流转卡创建: orderId={}", orderId);
            return;
        }
        if (!PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery())) {
            return;
        }
        LambdaQueryWrapper<DesignPackageEntity> packageQuery = new LambdaQueryWrapper<DesignPackageEntity>()
                .eq(DesignPackageEntity::getOrderId, orderId);
        if (event.getPackageIds() != null) {
            packageQuery.in(DesignPackageEntity::getId, event.getPackageIds());
        }
        packageQuery.orderByAsc(DesignPackageEntity::getId).last("FOR UPDATE");
        List<DesignPackageEntity> packages = designPackageMapper.selectList(packageQuery);
        if (event.getPackageIds() != null && packages.size() != Set.copyOf(event.getPackageIds()).size()) {
            throw new BusinessException("部分投产数据包不存在或不属于本单");
        }
        Map<Long, Integer> packageTypes = new HashMap<>();
        for (DesignPackageEntity pkg : packages) {
            Integer type = designPackageMapper.selectAssociatedType(orderId, pkg.getId());
            if (type == null) {
                throw new BusinessException("数据包 " + DesignDisplayFiles.packageCode(order, pkg) + " 缺少生产资料");
            }
            if (!ProductionConstants.ORDER_TYPE_MEDICAL.equals(type) && !ProductionConstants.ORDER_TYPE_NON_MEDICAL.equals(type)) {
                throw new BusinessException("数据包 " + DesignDisplayFiles.packageCode(order, pkg) + " 的生产资料来源冲突");
            }
            if (event.getPackageIds() == null && ProductionConstants.ORDER_TYPE_NON_MEDICAL.equals(type)) {
                throw new BusinessException("非器械生产交接缺少本次数据包范围");
            }
            packageTypes.put(pkg.getId(), type);
        }

        if (packages.isEmpty()) {
            log.warn("订单无数据包，跳过流转卡创建: orderId={}", orderId);
            return;
        }

        List<Long> createdRecordIds = new ArrayList<>();
        for (DesignPackageEntity pkg : packages) {
            try {
                Integer productionType = packageTypes.get(pkg.getId());
                if (ProductionConstants.ORDER_TYPE_NON_MEDICAL.equals(productionType)) {
                    ProductionRecordEntity created = createApplicationCard(order, pkg);
                    if (created != null) {
                        createdRecordIds.add(created.getId());
                    }
                    continue;
                }
                Map<Long, List<DesignProductEntity>> groupedByProduct =
                    groupByProductId(pkg.getId());

                if (groupedByProduct.isEmpty()) {
                    throw new BusinessException("医疗器械数据包 " + DesignDisplayFiles.packageCode(order, pkg) + " 缺少打印产品");
                }

                Set<Long> existingProductIds = existingMedicalProductIds(pkg.getId(), groupedByProduct.keySet(),
                        event.getPackageIds() != null);

                for (Map.Entry<Long, List<DesignProductEntity>> entry : groupedByProduct.entrySet()) {
                    Long productId = entry.getKey();
                    List<DesignProductEntity> productDesigns = entry.getValue();

                    // groupingBy保证列表非空，安全获取第一个元素的产品名称
                    String productName = productDesigns.get(0).getProductName();

                    // 幂等性检查：该产品流转卡已存在则跳过
                    if (existingProductIds.contains(productId)) {
                        log.info("数据包的该产品流转卡已存在，跳过创建: packageId={}, productId={}, productName={}",
                            pkg.getId(), productId, productName);
                        continue;
                    }

                    // 创建流转卡
                    ProductionRecordEntity record = createProductionRecord(order, pkg, productId, productDesigns);

                    // 创建产品记录
                    int productCount = createProductRecords(record, productDesigns);

                    // 创建工序记录
                    createProcessRecords(record.getId(), record.getOrderType());

                    // 更新流转卡产品总数和二维码
                    record.setTotalProductCount(productCount);
                    String qrContent = String.format("RECORD:%s|BATCH:%s",
                        record.getRecordNo(), record.getProductionBatchNo());
                    record.setQrCodeUrl(qrContent);
                    recordMapper.updateById(record);

                    createdRecordIds.add(record.getId());

                    log.info("创建生产流转卡: recordNo={}, packageId={}, productId={}, productName={}, productCount={}",
                        record.getRecordNo(), pkg.getId(), productId, productName, productCount);
                }

            } catch (Exception e) {
                log.error("创建生产流转卡失败: orderId={}, packageId={}, packageCode={}",
                    orderId, pkg.getId(), pkg.getPackageCode(), e);
                throw e;
            }
        }

        log.info("设计完成自动创建流转卡完成: orderId={}, packageCount={}, recordCount={}",
            orderId, packages.size(), createdRecordIds.size());

        if (!createdRecordIds.isEmpty()) {
            publishAfterCommit(new ProductionCardsCreatedEvent(this, createdRecordIds));
        }
    }

    private Set<Long> existingMedicalProductIds(Long packageId, Set<Long> plannedIds, boolean scopedHandoff) {
        var existing = recordMapper.selectList(new LambdaQueryWrapper<ProductionRecordEntity>()
                .eq(ProductionRecordEntity::getDesignPackageId, packageId).last("FOR UPDATE"));
        Set<Long> productIds = new HashSet<>();
        for (ProductionRecordEntity card : existing) {
            if (card.getProcessingApplicationId() != null || !ProductionConstants.ORDER_TYPE_MEDICAL.equals(card.getOrderType())
                    || !plannedIds.contains(card.getProductId()) || !productIds.add(card.getProductId())) {
                throw new BusinessException("已有流转卡与本次医疗器械打印产品不一致");
            }
            if (scopedHandoff) {
                var pieces = productMapper.selectList(new LambdaQueryWrapper<ProductionProductEntity>()
                        .eq(ProductionProductEntity::getProductionRecordId, card.getId()).last("FOR UPDATE"));
                if (pieces.isEmpty() || !Objects.equals(card.getTotalProductCount(), pieces.size())
                        || pieces.stream().anyMatch(piece -> piece.getProcessingItemId() != null)) {
                    throw new BusinessException("已有医疗器械生产件与流转卡不一致");
                }
                verifyProcessRoute(card);
            }
        }
        return productIds;
    }

    private void publishAfterCommit(ProductionCardsCreatedEvent event) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            eventPublisher.publishEvent(event);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                eventPublisher.publishEvent(event);
            }
        });
    }

    /**
     * 创建单张流转卡，生成流转卡编号和生产批号，初始状态为设计完成
     *
     * @param order 订单信息
     * @param pkg 数据包信息
     * @param productId 产品ID
     * @param designProducts 设计产品列表
     * @return 流转卡实体
     */
    private ProductionRecordEntity createProductionRecord(OrderMainEntity order, DesignPackageEntity pkg,
                                                          Long productId, List<DesignProductEntity> designProducts) {
        DesignProductEntity design = designProducts.get(0);
        String productName = design.getProductName();
        // 图纸按设计时的分类生成。旧打印信息未保存分类时才查主数据。
        String productCategory = design.getProductCategory();
        String productCategoryName = design.getProductCategoryName();
        if (productCategory == null || productCategory.isBlank()) {
            ProductEntity productMaster = basicProductMapper.selectById(productId);
            if (productMaster != null) {
                productCategory = productMaster.getCategory();
                productCategoryName = productMaster.getCategoryName();
            }
        }

        ProductionRecordEntity record = newCard(order, pkg, ProductionConstants.ORDER_TYPE_MEDICAL);

        // 从设计产品中提取材质信息
        String material = extractMaterialFromDesignProducts(designProducts);
        record.setMaterial(material);

        // 设置产品信息
        record.setProductId(productId);
        record.setProductName(productName);
        record.setProductCategory(productCategory);
        record.setProductCategoryName(productCategoryName);

        recordMapper.insert(record);

        log.info("创建生产流转卡记录: packageId={}, productId={}, productName={}, recordNo={}",
            pkg.getId(), productId, productName, record.getRecordNo());

        return record;
    }

    private ProductionRecordEntity newCard(OrderMainEntity order, DesignPackageEntity pkg, Integer productionType) {
        // 构建流转卡实体
        ProductionRecordEntity record = new ProductionRecordEntity();
        record.setRecordNo(codeGeneratorService.generate(ProductionConstants.PRODUCTION_RECORD_NO));
        record.setOrderId(order.getId());
        record.setOrderCode(order.getOrderCode());
        record.setOrderType(productionType);
        record.setDesignPackageId(pkg.getId());
        record.setBatchId(pkg.getBatchId());
        record.setDesignPackageCode(pkg.getPackageCode());
        record.setProductionBatchNo(generateBatchNo());
        record.setHospitalName(order.getHospitalName());
        record.setHospitalDeptName(order.getHospitalDeptName());
        record.setDoctorName(order.getDoctorName());
        record.setPatientName(order.getPatientName());
        record.setIsUrgent(order.getIsUrgent());
        record.setIsPostal(order.getIsPostal());
        record.setExpectedDeliveryDate(order.getExpectedDeliveryDate());

        record.setStatus(FlowStatusEnum.DESIGN_COMPLETED.getValue());
        return record;
    }

    /** 在同一事务锁定申请，使重放和并发事件看到已经提交的生产件。 */
    private ProductionRecordEntity createApplicationCard(OrderMainEntity order, DesignPackageEntity pkg) {
        ProcessingApplicationEntity application = applicationMapper.selectOne(new LambdaQueryWrapper<ProcessingApplicationEntity>()
                .eq(ProcessingApplicationEntity::getOrderId, order.getId())
                .eq(ProcessingApplicationEntity::getPackageId, pkg.getId()).last("FOR UPDATE"));
        if (application == null) {
            var issued = recordMapper.selectList(new LambdaQueryWrapper<ProductionRecordEntity>()
                    .eq(ProductionRecordEntity::getDesignPackageId, pkg.getId()).last("FOR UPDATE"));
            if (!issued.isEmpty() && issued.stream().allMatch(card -> Objects.equals(card.getOrderId(), order.getId())
                    && ProductionConstants.ORDER_TYPE_NON_MEDICAL.equals(card.getOrderType())
                    && card.getProductId() != null && card.getProcessingApplicationId() == null)) {
                return null;
            }
        }
        if (application == null || !"ARCHIVED".equals(application.getStatus()) || application.getArchivedDocumentId() == null
                || !Objects.equals(application.getPackageId(), pkg.getId()) || !Objects.equals(application.getOrderId(), order.getId())) {
            throw new BusinessException("数据包 " + DesignDisplayFiles.packageCode(order, pkg) + " 缺少已归档的加工申请单");
        }
        ProcessingApplicationDocumentEntity document = applicationDocumentMapper.selectOne(new LambdaQueryWrapper<ProcessingApplicationDocumentEntity>()
                .eq(ProcessingApplicationDocumentEntity::getId, application.getArchivedDocumentId()).last("FOR UPDATE"));
        if (document == null || !Objects.equals(application.getId(), document.getApplicationId())
                || !Objects.equals(application.getRevision(), document.getRevision())
                || document.getFileId() == null || document.getFileId().isBlank()) {
            throw new BusinessException("加工申请归档文件与内容版本不一致");
        }
        List<ProcessingApplicationItemEntity> items = applicationItemMapper.selectList(
                new LambdaQueryWrapper<ProcessingApplicationItemEntity>()
                        .eq(ProcessingApplicationItemEntity::getApplicationId, application.getId())
                        .orderByAsc(ProcessingApplicationItemEntity::getSortOrder, ProcessingApplicationItemEntity::getId).last("FOR UPDATE"));
        long total = 0;
        for (ProcessingApplicationItemEntity item : items) {
            if (item.getPackageFileId() == null || item.getFileName() == null || item.getFileName().isBlank()
                    || item.getMaterialName() == null || item.getMaterialName().isBlank()
                    || item.getQuantity() == null || item.getQuantity() < 1) {
                throw new BusinessException("加工申请行缺少有效模型、材质或数量");
            }
            total += item.getQuantity();
        }
        if (total < 1 || total > 99) {
            throw new BusinessException("同一加工申请必须生产1至99件产品，当前计划生产" + total + "件");
        }
        List<ProductionRecordEntity> existing = recordMapper.selectList(new LambdaQueryWrapper<ProductionRecordEntity>()
                .eq(ProductionRecordEntity::getDesignPackageId, pkg.getId()).last("FOR UPDATE"));
        if (!existing.isEmpty()) {
            ProductionRecordEntity card = existing.get(0);
            if (existing.size() != 1 || !ProductionConstants.ORDER_TYPE_NON_MEDICAL.equals(card.getOrderType())
                    || card.getProductId() != null || !Objects.equals(card.getProcessingApplicationId(), application.getId())
                    || !Objects.equals(card.getTotalProductCount(), (int) total)) {
                throw new BusinessException("已有流转卡与本次加工申请不一致");
            }
            verifyApplicationProducts(card.getId(), items);
            verifyProcessRoute(card);
            return null;
        }
        ProductionRecordEntity record = newCard(order, pkg, ProductionConstants.ORDER_TYPE_NON_MEDICAL);
        record.setProcessingApplicationId(application.getId());
        record.setProductName("加工申请");
        record.setExpectedDeliveryDate(application.getDeliveryTime());
        record.setMaterial(items.stream().map(item -> item.getColorName() == null ? item.getMaterialName()
                        : item.getColorName() + item.getMaterialName())
                .distinct().collect(Collectors.joining("、")));
        record.setTotalProductCount((int) total);
        record.setQrCodeUrl("RECORD:" + record.getRecordNo() + "|BATCH:" + record.getProductionBatchNo());
        recordMapper.insert(record);
        for (ProcessingApplicationItemEntity item : items) {
            String filename = item.getFileName();
            int length = Math.min(200, filename.codePointCount(0, filename.length()));
            String displayName = filename.substring(0, filename.offsetByCodePoints(0, length));
            for (int index = 0; index < item.getQuantity(); index++) {
                ProductionProductEntity product = new ProductionProductEntity();
                product.setProductionRecordId(record.getId());
                product.setProcessingItemId(item.getId());
                product.setPrintFileId(item.getPackageFileId());
                product.setFileName(filename);
                product.setProductName(item.getProductName() == null ? displayName : item.getProductName());
                product.setSpecName(item.getSpecName());
                product.setColorName(item.getColorName());
                product.setMaterialName(item.getMaterialName());
                product.setStatus(ProductStatusEnum.PENDING.getCode());
                productMapper.insert(product);
            }
        }
        createProcessRecords(record.getId(), record.getOrderType());
        return record;
    }

    private void verifyApplicationProducts(Long recordId, List<ProcessingApplicationItemEntity> items) {
        List<ProductionProductEntity> products = productMapper.selectList(new LambdaQueryWrapper<ProductionProductEntity>()
                .eq(ProductionProductEntity::getProductionRecordId, recordId).last("FOR UPDATE"));
        if (products.size() != items.stream().mapToInt(ProcessingApplicationItemEntity::getQuantity).sum()) {
            throw new BusinessException("已有生产件数量与加工申请不一致");
        }
        for (ProcessingApplicationItemEntity item : items) {
            long count = products.stream().filter(product ->
                    Objects.equals(item.getId(), product.getProcessingItemId())
                    && Objects.equals(item.getPackageFileId(), product.getPrintFileId())
                    && Objects.equals(item.getFileName(), product.getFileName())
                    && (item.getProductName() == null || Objects.equals(item.getProductName(), product.getProductName()))
                    && Objects.equals(item.getSpecName(), product.getSpecName())
                    && Objects.equals(item.getColorName(), product.getColorName())
                    && Objects.equals(item.getMaterialName(), product.getMaterialName())).count();
            if (count != item.getQuantity()) {
                throw new BusinessException("已有生产件与加工申请行不一致");
            }
        }
    }

    private void verifyProcessRoute(ProductionRecordEntity card) {
        var existing = processMapper.selectList(new LambdaQueryWrapper<ProductionProcessEntity>()
                .eq(ProductionProcessEntity::getProductionRecordId, card.getId())
                .orderByAsc(ProductionProcessEntity::getProcessOrder).last("FOR UPDATE"));
        List<String> expected = ProcessTypeEnum.forProductionType(card.getOrderType()).stream()
                .map(ProcessTypeEnum::getCode).toList();
        if (!expected.equals(existing.stream().map(ProductionProcessEntity::getProcessType).toList())) {
            throw new BusinessException("已有工序与流转卡生产类型不一致");
        }
    }

    /**
     * 从设计产品中提取材质信息（拼接颜色+材质，多种组合则用顿号分隔）
     *
     * @param designProducts 设计产品列表
     * @return 材质描述
     */
    private String extractMaterialFromDesignProducts(List<DesignProductEntity> designProducts) {
        if (designProducts.isEmpty()) {
            return null;
        }

        // 拼接颜色+材质，去重后用顿号分隔
        Set<String> materialDescriptions = designProducts.stream()
                .map(dp -> {
                    String color = dp.getColorName();
                    String material = dp.getMaterialName();
                    if (material == null || material.isBlank()) {
                        return null;
                    }
                    if (color != null && !color.isBlank()) {
                        return color + material;
                    }
                    return material;
                })
                .filter(desc -> desc != null)
                .collect(Collectors.toSet());

        if (materialDescriptions.isEmpty()) {
            return null;
        }
        return String.join("、", materialDescriptions);
    }

    /**
     * 按设计行数量创建成品，多个模型作为每件成品的明细保存。
     *
     * @param record 流转卡实体
     * @param designProducts 设计产品列表
     * @return 总产品数
     */
    private int createProductRecords(ProductionRecordEntity record, List<DesignProductEntity> designProducts) {
        if (designProducts.isEmpty()) {
            return 0;
        }

        long plannedCount = designProducts.stream().mapToLong(this::productionQuantity).sum();
        if (plannedCount > 99) {
            throw new BusinessException("同一工单最多支持99件产品，当前计划生产" + plannedCount + "件");
        }

        // 批量查询所有设计产品的关联文件（优化N+1查询）
        List<Long> designProductIds = designProducts.stream()
            .map(DesignProductEntity::getId)
            .collect(Collectors.toList());

        List<DesignProductFileEntity> allFiles = designProductFileMapper.selectList(
            new LambdaQueryWrapper<DesignProductFileEntity>()
                .in(DesignProductFileEntity::getDesignProductId, designProductIds)
                .orderByAsc(DesignProductFileEntity::getSortOrder, DesignProductFileEntity::getId));

        Map<Long, List<DesignProductFileEntity>> filesByProductId = allFiles.stream()
            .collect(Collectors.groupingBy(DesignProductFileEntity::getDesignProductId));

        for (DesignProductEntity dp : designProducts) {
            List<DesignProductFileEntity> files = filesByProductId.getOrDefault(dp.getId(), List.of());
            Set<Long> fileIds = new HashSet<>();
            for (DesignProductFileEntity file : files) {
                if (!fileIds.add(file.getPackageFileId())) {
                    throw new BusinessException("设计产品 " + dp.getId() + " 重复关联模型文件 " + file.getPackageFileId());
                }
            }
            int qty = productionQuantity(dp);
            for (int i = 0; i < qty; i++) {
                ProductionProductEntity product = new ProductionProductEntity();
                product.setProductionRecordId(record.getId());
                product.setProductName(dp.getProductName());
                product.setSpecName(dp.getSpecName());
                product.setCertNo(dp.getCertNo());
                product.setMaterialName(dp.getMaterialName());
                product.setColorName(dp.getColorName());
                if (!files.isEmpty()) {
                    DesignProductFileEntity first = files.get(0);
                    product.setPrintFileId(first.getPackageFileId());
                    product.setFileName(first.getPackageFileName());
                }
                product.setStatus(ProductStatusEnum.PENDING.getCode());
                productMapper.insert(product);
                if (files.size() > 1) {
                    productModelMapper.insertForProduct(product.getId(), dp.getId(), files);
                }
            }
        }
        return (int) plannedCount;
    }

    private int productionQuantity(DesignProductEntity designProduct) {
        Integer quantity = designProduct.getQuantity();
        return quantity != null && quantity > 0 ? quantity : 1;
    }


    /**
     * 按订单类型创建工序记录：医疗器械5个（打印+清洗+固化+清洁干燥+包装），非医疗器械2个（打印+包装）
     *
     * @param recordId 流转卡ID
     * @param orderType 订单类型
     */
    private void createProcessRecords(Long recordId, Integer orderType) {
        // 根据订单类型确定工序列表
        List<ProcessTypeEnum> processTypes = ProcessTypeEnum.forProductionType(orderType);

        // 创建工序记录
        for (int i = 0; i < processTypes.size(); i++) {
            ProcessTypeEnum pt = processTypes.get(i);
            ProductionProcessEntity process = new ProductionProcessEntity();
            process.setProductionRecordId(recordId);
            process.setProcessType(pt.getCode());
            process.setProcessName(pt.getDesc());
            process.setProcessOrder(i + 1);
            process.setStatus(ProcessStatusEnum.PENDING.getCode());
            processMapper.insert(process);
        }
    }

    /**
     * 按产品ID分组设计产品
     *
     * @param packageId 数据包ID
     * @return 按产品ID分组的设计产品Map，key为产品ID
     */
    private Map<Long, List<DesignProductEntity>> groupByProductId(Long packageId) {
        // 1. 查询数据包下的所有设计产品
        List<DesignProductEntity> designProducts = designProductMapper.selectList(
            new LambdaQueryWrapper<DesignProductEntity>()
                .eq(DesignProductEntity::getPackageId, packageId));

        if (CollUtil.isEmpty(designProducts)) {
            return Collections.emptyMap();
        }

        // 2. 直接按产品ID分组
        Map<Long, List<DesignProductEntity>> groupedByProduct = designProducts.stream()
            .filter(dp -> dp.getProductId() != null)
            .collect(Collectors.groupingBy(DesignProductEntity::getProductId));

        return groupedByProduct;
    }

    /**
     * 生成生产批号：日期（YYMMDD格式）
     *
     * @return 生产批号，格式如 260630
     */
    private String generateBatchNo() {
        LocalDate now = LocalDate.now();
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyMMdd");
        return now.format(formatter);
    }
}
