package com.yigongbao.module.production.record.service.impl;

import com.yigongbao.module.production.helper.ProductionDisplay;
import com.yigongbao.module.design.helper.DesignDisplayFiles;
import com.yigongbao.module.basic.file.service.OrderFileDisplay;
import com.yigongbao.module.basic.file.vo.FileVO;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.constant.ColumnConfigConstants;
import com.yigongbao.common.util.ColumnConfigMergeUtil;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.RoleCodeEnum;
import com.yigongbao.common.constant.StatusConstants;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.common.service.PrinterRecordUsageChecker;
import com.yigongbao.flow.enums.FlowActionEnum;
import com.yigongbao.flow.enums.FlowPhaseEnum;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.flow.facade.FlowFacade;
import com.yigongbao.flow.service.FlowStatusColorResolver;
import com.yigongbao.flow.operator.FlowOperator;
import com.yigongbao.flow.result.TransitionResult;
import com.yigongbao.module.basic.code.service.CodeGeneratorService;
import com.yigongbao.module.basic.device.entity.DeviceEntity;
import com.yigongbao.module.basic.device.enums.DeviceTypeEnum;
import com.yigongbao.module.basic.device.mapper.DeviceMapper;
import com.yigongbao.module.design.entity.DesignDrawingEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.yigongbao.module.design.mapper.ProcessingApplicationMapper;
import com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper;
import com.yigongbao.module.design.entity.DesignInstructionEntity;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.production.listener.ProductionProgressReconciler;
import com.yigongbao.module.design.mapper.DesignDrawingMapper;
import com.yigongbao.module.design.mapper.DesignInstructionMapper;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.order.mapper.OrderModificationApplyMapper;
import com.yigongbao.module.order.helper.OrderQueryHelper;
import com.yigongbao.module.production.record.vo.*;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.mapper.UserMapper;
import com.yigongbao.module.production.constants.ProductionConstants;
import com.yigongbao.module.production.enums.ProcessStatusEnum;
import com.yigongbao.module.production.enums.ProcessTypeEnum;
import com.yigongbao.module.production.enums.ProductStatusEnum;
import com.yigongbao.module.production.process.entity.ProductionProcessEntity;
import com.yigongbao.module.production.process.mapper.ProductionProcessMapper;
import com.yigongbao.module.production.product.entity.ProductionProductEntity;
import com.yigongbao.module.production.product.mapper.ProductionProductMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductModelMapper;
import com.yigongbao.module.production.product.mapper.ProductionProductModelMapper.ModelFile;
import com.yigongbao.module.production.product.vo.ProductionProductVO;
import com.yigongbao.module.production.record.dto.AssignDeviceDTO;
import com.yigongbao.module.production.record.dto.AssignProductWeightDTO;
import com.yigongbao.module.production.record.dto.ProductionRecordPageDTO;
import com.yigongbao.module.production.record.dto.ProductionRecordStatisticsQueryDTO;
import com.yigongbao.module.production.record.dto.ProductLedgerExportDTO;
import com.yigongbao.module.production.record.dto.SaveProductionColumnConfigDTO;
import com.yigongbao.module.production.record.dto.SubmitBatchNoDTO;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import com.yigongbao.module.production.record.service.IProductionRecordService;
import com.yigongbao.module.production.record.service.PrinterAvailabilityService;
import com.yigongbao.module.production.helper.FlowCardExcelBuilder;
import com.yigongbao.module.production.helper.PostProcessingScheduleCalculator;
import com.yigongbao.common.event.ProductionCardClaimedEvent;
import com.yigongbao.module.production.device.service.IDeviceUsageCounterService;
import com.yigongbao.module.production.product.service.IProductNumberService;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.enums.SystemConfigKeyEnum;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.system.user.service.UserService;
import com.yigongbao.module.system.user.service.UserHospitalService;
import com.yigongbao.common.enums.DataScopeTypeEnum;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 生产流转卡服务实现
 * 负责流转卡的查询、状态流转、设备分配、批号管理，以及 Flow 聚合触发逻辑
 *
 * @author hanjor
 * @date 2026-05-27
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductionRecordServiceImpl extends ServiceImpl<ProductionRecordMapper, ProductionRecordEntity>
        implements IProductionRecordService {

    private final CodeGeneratorService codeGeneratorService;
    private final DesignPackageMapper designPackageMapper;
    private final DesignInstructionMapper designInstructionMapper;
    private final DesignDrawingMapper designDrawingMapper;
    private final ProcessingApplicationMapper applicationMapper;
    private final ProcessingApplicationDocumentMapper applicationDocumentMapper;
    private final OrderMainMapper orderMainMapper;
    private final OrderModificationApplyMapper modificationApplies;
    private final DeviceMapper deviceMapper;
    private final UserMapper userMapper;
    private final ProductionProductMapper productMapper;
    private final ProductionProductModelMapper productModelMapper;
    private final ProductionProcessMapper processMapper;
    private final FlowFacade flowFacade;
    private final FlowCardExcelBuilder flowCardExcelBuilder;
    private final com.yigongbao.module.production.helper.ProductLedgerExcelBuilder productLedgerExcelBuilder;
    private final com.yigongbao.module.basic.file.service.FileService fileService;
    private final ConfigService configService;
    private final UserService userService;
    private final UserHospitalService userHospitalService;
    private final OrderQueryHelper orderQueryHelper;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final IDeviceUsageCounterService deviceUsageCounterService;
    private final IProductNumberService productNumberService;
    private final PrinterRecordUsageChecker printerDeviceUsageChecker;
    private final PrinterAvailabilityService printerAvailabilityService;
    private final FlowStatusColorResolver flowStatusColorResolver;
    private static final List<Integer> NORMAL_PRODUCTION_STATUSES = List.of(
            FlowStatusEnum.DESIGN_COMPLETED.getValue(),
            FlowStatusEnum.PENDING_PRINT.getValue(),
            FlowStatusEnum.PRINTING.getValue(),
            FlowStatusEnum.PRINT_COMPLETED.getValue(),
            FlowStatusEnum.POST_PROCESSING.getValue(),
            FlowStatusEnum.QC_IN_PROGRESS.getValue(),
            FlowStatusEnum.PACKING.getValue(),
            FlowStatusEnum.PENDING_WAREHOUSE_IN.getValue(),
            FlowStatusEnum.WAREHOUSED.getValue(),
            FlowStatusEnum.WAREHOUSE_OUT.getValue(),
            FlowStatusEnum.COMPLETED.getValue()
    );

    @Override
    public ProductionRecordStatisticsVO getStatistics(ProductionRecordStatisticsQueryDTO query) {
        if (query == null) {
            query = new ProductionRecordStatisticsQueryDTO();
        }
        if (query.getOrderCreateTimeEnd() != null) {
            query.setOrderCreateTimeEnd(toExclusiveEndTime(query.getOrderCreateTimeEnd()));
        }
        var visibility = new LambdaQueryWrapper<ProductionRecordEntity>();
        currentCardScope(null).applyTo(visibility);
        ProductionRecordStatisticsVO result = baseMapper.selectStatistics(query, visibility);
        return result == null ? new ProductionRecordStatisticsVO() : result;
    }

    private static final Set<String> DEVICE_OPERATION_ROLES = Set.of(
            RoleCodeEnum.ADMIN.getCode(),
            RoleCodeEnum.COMPANY_ADMIN.getCode(),
            RoleCodeEnum.PRODUCTION_WORKER.getCode(),
            RoleCodeEnum.PRODUCTION_MANAGER.getCode());

    private static final Map<Integer, FlowActionEnum> ACTION_TO_REACH_STATUS = Map.of(
            FlowStatusEnum.PENDING_PRINT.getValue(), FlowActionEnum.DOWNLOAD_DATA_PACKAGE,
            FlowStatusEnum.PRINTING.getValue(), FlowActionEnum.START_PRINT,
            FlowStatusEnum.PRINT_COMPLETED.getValue(), FlowActionEnum.COMPLETE_PRINT,
            FlowStatusEnum.POST_PROCESSING.getValue(), FlowActionEnum.START_POST_PROCESSING,
            FlowStatusEnum.QC_IN_PROGRESS.getValue(), FlowActionEnum.COMPLETE_POST_PROCESSING,
            FlowStatusEnum.PACKING.getValue(), FlowActionEnum.QC_PASS,
            FlowStatusEnum.PENDING_WAREHOUSE_IN.getValue(), FlowActionEnum.COMPLETE_PACKING,
            FlowStatusEnum.WAREHOUSED.getValue(), FlowActionEnum.COMPLETE_WAREHOUSE_IN,
            FlowStatusEnum.WAREHOUSE_OUT.getValue(), FlowActionEnum.COMPLETE_WAREHOUSE_OUT
    );

    /** 查询流转卡详情，包含产品列表、当前工序中文名和设计文件信息 */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    public ProductionRecordVO getRecordDetail(Long id) {
        ProductionRecordEntity record = baseMapper.selectDetailById(id);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        return toReadableDetail(record);
    }

    // 两个详情入口使用同一事务快照读取卡、待审申请和文件，防止审批软删与文件授权混读。
    private ProductionRecordVO toReadableDetail(ProductionRecordEntity record) {
        CardReadAccess access = currentCardAccess(record.getOrderId(), record.getProcessingApplicationId() != null);
        if (!access.cards().includes(record)) {
            throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        }
        ProductionRecordVO vo = new ProductionRecordVO();
        BeanUtil.copyProperties(record, vo);
        OrderMainEntity detailOrder = orderMainMapper.selectById(record.getOrderId());
        if (record.getProcessingApplicationId() != null && detailOrder == null) {
            throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        }
        vo.setOrderCode(ProductionDisplay.code(detailOrder));
        vo.setProductName(DesignDisplayFiles.fileName(detailOrder, record.getProductName()));
        vo.setDesignPackageCode(null);
        vo.setProvideUdi(record.resolveProvideUdi(detailOrder));
        if (detailOrder != null) {
            vo.setPublicOrderCode(detailOrder.getPublicOrderCode());
            vo.setDesignerRemark(detailOrder.getDesignerRemark());
        }
        fillCurrentProcessName(vo);
        fillStatusColors(vo);
        List<ProductionProductEntity> products = productMapper.selectList(
                new LambdaQueryWrapper<ProductionProductEntity>()
                        .eq(ProductionProductEntity::getProductionRecordId, record.getId()));
        Map<Long, List<String>> modelsByProduct = productModelMapper.listFilesForRecord(record.getId()).stream()
                .collect(Collectors.groupingBy(ModelFile::productId,
                        Collectors.mapping(ModelFile::fileName, Collectors.toList())));
        vo.setProducts(products.stream().map(product -> {
            ProductionProductVO item = toProductVO(product);
            List<String> models = modelsByProduct.get(product.getId());
            if (models == null) {
                models = StrUtil.isBlank(product.getFileName()) ? List.of() : List.of(product.getFileName());
            }
            ProductionDisplay.projectNames(item, detailOrder);
            item.setModelFileNames(models.stream().map(name -> DesignDisplayFiles.fileName(detailOrder, name)).toList());
            return item;
        }).toList());
        if (FlowStatusEnum.DESIGN_COMPLETED.getValue().equals(record.getStatus())) {
            vo.setClaimPausedByPrintCancellation(modificationApplies.hasActivePrintCancellationAt(
                    record.getOrderId(), record.getDetailReadTime()));
        }
        fillDesignFiles(vo, record, detailOrder, access.archives().includes(record));
        fillFlowCardFile(vo, record, detailOrder);
        return vo;
    }

    private void fillDesignFiles(ProductionRecordVO vo, ProductionRecordEntity record, OrderMainEntity order, boolean canReadArchive) {
        Long designPackageId = record.getDesignPackageId();
        if (designPackageId == null) return;
        DesignPackageEntity pkg = designPackageMapper.selectById(designPackageId);
        if (order != null && pkg != null && Objects.equals(pkg.getOrderId(), record.getOrderId())) {
            vo.setDesignPackageCode(DesignDisplayFiles.packageCode(order, pkg));
            String name = DesignDisplayFiles.packageName(order, pkg);
            FileVO pkgFile = displayFile(vo.isClaimPausedByPrintCancellation() ? null : pkg.getFileUrl(),
                    pkg.getFileId(), name, order, false);
            pkgFile.setFileSize(pkg.getFileSize());
            vo.setDataPackageFile(pkgFile);

            if (record.getProcessingApplicationId() != null) {
                if (canReadArchive) {
                    fillArchivedApplication(vo, record, order);
                }
                return;
            }
            DesignInstructionEntity instruction = designInstructionMapper.selectOne(
                    new LambdaQueryWrapper<DesignInstructionEntity>()
                            .eq(DesignInstructionEntity::getPackageId, designPackageId)
                            .orderByDesc(DesignInstructionEntity::getVersionSeq)
                            .last("LIMIT 1"));
            if (instruction != null) {
                boolean revised = StrUtil.isNotBlank(instruction.getRevisedFileUrl());
                vo.setInstructionFile(documentFile(revised ? instruction.getRevisedFileUrl() : instruction.getTemplateFileUrl(),
                        revised ? instruction.getRevisedFileId() : instruction.getTemplateFileId(), "生产指令单",
                        !revised && StatusConstants.SOURCE_TYPE_AUTO.equals(instruction.getSourceType()), order));
            }

            DesignDrawingEntity drawing = designDrawingMapper.selectOne(
                    new LambdaQueryWrapper<DesignDrawingEntity>()
                            .eq(DesignDrawingEntity::getPackageId, designPackageId)
                            .eq(DesignDrawingEntity::getProductCategory, record.getProductCategory())
                            .orderByDesc(DesignDrawingEntity::getVersionSeq)
                            .last("LIMIT 1"));
            if (drawing != null) {
                boolean revised = StrUtil.isNotBlank(drawing.getRevisedFileUrl());
                vo.setDrawingFile(documentFile(revised ? drawing.getRevisedFileUrl() : drawing.getTemplateFileUrl(),
                        revised ? drawing.getRevisedFileId() : drawing.getTemplateFileId(), "产品图纸",
                        !revised && StatusConstants.SOURCE_TYPE_AUTO.equals(drawing.getSourceType()), order));
            }
        }
    }

    private FileVO documentFile(String url, String fileId, String label, boolean generatedWorkbook, OrderMainEntity order) {
        FileVO metadata = fileService.getMetadataByUrl(url);
        String name = metadata == null ? null : DesignDisplayFiles.fileName(order, metadata.getFileName());
        String extension = metadata == null ? null : metadata.getFileExt();
        if (StrUtil.isBlank(extension)) {
            String path = StrUtil.blankToDefault(name, StrUtil.subBefore(StrUtil.subBefore(url, "?", false), "#", false));
            extension = org.springframework.util.StringUtils.getFilenameExtension(path);
        }
        if (StrUtil.isBlank(extension) && generatedWorkbook) extension = "xlsx";
        if (StrUtil.isBlank(name)) name = StrUtil.isBlank(extension) ? label : label + "." + extension;
        FileVO view = displayFile(url, fileId, name, order, true);
        view.setFileExt(extension);
        if (metadata != null) view.setFileType(metadata.getFileType());
        return view;
    }

    private void fillArchivedApplication(ProductionRecordVO vo, ProductionRecordEntity record, OrderMainEntity order) {
        ProcessingApplicationEntity app = applicationMapper.selectById(record.getProcessingApplicationId());
        if (app == null || !"ARCHIVED".equals(app.getStatus())
                || !Objects.equals(app.getPackageId(), record.getDesignPackageId())
                || !Objects.equals(app.getOrderId(), record.getOrderId()) || app.getArchivedDocumentId() == null) {
            throw new BusinessException("生产卡关联的加工申请档案不存在");
        }
        ProcessingApplicationDocumentEntity doc = applicationDocumentMapper.selectById(app.getArchivedDocumentId());
        if (doc == null || !Objects.equals(doc.getApplicationId(), app.getId())
                || !Objects.equals(doc.getRevision(), app.getRevision())) {
            throw new BusinessException("加工申请归档版本不一致");
        }
        vo.setProcessingApplicationFile(OrderFileDisplay.project(fileService, fileService.getById(doc.getFileId()),
                order.getOrderCode(), order.getPublicOrderCode()));
        vo.setProcessingPostalAddress(app.getPostalAddress());
        vo.setProcessingDeliveryTime(app.getDeliveryTime());
    }

    /** 填充最近一次生成的流转卡Excel文件；Excel只在用户显式点击生成时重新生成。 */
    private void fillFlowCardFile(ProductionRecordVO vo, ProductionRecordEntity record, OrderMainEntity order) {
        if (StrUtil.isBlank(record.getFlowCardFileUrl())) {
            return;
        }
        vo.setFlowCardFile(buildFlowCardFileVO(record, order));
    }

    /** 通过流转卡编号查询详情（扫码入口） */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    public ProductionRecordVO getByRecordNo(String recordNo) {
        ProductionRecordEntity record = baseMapper.selectDetailByRecordNo(recordNo);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        return toReadableDetail(record);
    }

    /** 获取流转卡二维码内容 */
    @Override
    public String getQrCodeUrl(Long id) {
        ProductionRecordEntity record = getById(id);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        return record.getQrCodeUrl();
    }

    /** 分页查询流转卡列表；支持关键字和时间范围过滤，批量关联查询避免 N+1 */
    @Override
    public IPage<ProductionRecordVO> pageRecords(ProductionRecordPageDTO dto) {
        Page<ProductionRecordEntity> page = new Page<>(dto.getPageNum(), dto.getPageSize());
        LambdaQueryWrapper<ProductionRecordEntity> wrapper = new LambdaQueryWrapper<ProductionRecordEntity>()
                .orderByDesc(ProductionRecordEntity::getCreateTime);
        if (dto.getStatuses() != null && !dto.getStatuses().isEmpty()) {
            wrapper.in(ProductionRecordEntity::getStatus, dto.getStatuses());
        } else if (dto.getStatus() != null) {
            // 根据 includeFollowingStatuses 决定查询方式
            if (Boolean.TRUE.equals(dto.getIncludeFollowingStatuses())) {
                // 质检接口：使用 >= 范围查询（包含后续阶段，排除已取消）
                wrapper.ge(ProductionRecordEntity::getStatus, dto.getStatus())
                       .lt(ProductionRecordEntity::getStatus, FlowStatusEnum.CANCELLED.getValue());
            } else {
                // 生产流转卡列表：精确匹配
                wrapper.eq(ProductionRecordEntity::getStatus, dto.getStatus());
            }
        }
        currentCardScope(null).applyTo(wrapper);
        wrapper.eq(dto.getProcessingCenterId() != null, ProductionRecordEntity::getProcessingCenterId, dto.getProcessingCenterId());
        wrapper.like(StrUtil.isNotBlank(dto.getRecordNo()), ProductionRecordEntity::getRecordNo, dto.getRecordNo());
        if (dto.getKeyword() != null && !dto.getKeyword().isBlank()) {
            String kw = dto.getKeyword();
            wrapper.and(w -> w
                    .apply(ProductionRecordMapper.MATCH_PUBLIC_CODES, "%" + kw + "%")
                    .or().like(ProductionRecordEntity::getPatientName, kw));
        }
        // 按订单创建时间范围过滤（join order_main）
        if (dto.getOrderCreateTimeStart() != null || dto.getOrderCreateTimeEnd() != null) {
            List<Long> orderIds = orderMainMapper.selectList(
                    new LambdaQueryWrapper<OrderMainEntity>()
                            .ge(dto.getOrderCreateTimeStart() != null, OrderMainEntity::getCreateTime, dto.getOrderCreateTimeStart())
                            .lt(dto.getOrderCreateTimeEnd() != null, OrderMainEntity::getCreateTime, toExclusiveEndTime(dto.getOrderCreateTimeEnd()))
                            .select(OrderMainEntity::getId))
                    .stream().map(OrderMainEntity::getId).collect(Collectors.toList());
            if (orderIds.isEmpty()) {
                return page.convert(e -> new ProductionRecordVO());
            }
            wrapper.in(ProductionRecordEntity::getOrderId, orderIds);
        }
        Page<ProductionRecordEntity> result = page(page, wrapper);
        if (result.getRecords().isEmpty()) {
            return result.convert(e -> new ProductionRecordVO());
        }
        // 批量查询关联数据，避免 N+1
        List<Long> recordIds = result.getRecords().stream()
                .map(ProductionRecordEntity::getId).collect(Collectors.toList());
        List<ProductionProductEntity> allProducts = productMapper.selectList(
                new LambdaQueryWrapper<ProductionProductEntity>()
                        .in(ProductionProductEntity::getProductionRecordId, recordIds));
        java.util.Map<Long, List<ProductionProductVO>> productMap = allProducts.stream()
                .collect(Collectors.groupingBy(
                        ProductionProductEntity::getProductionRecordId,
                        Collectors.mapping(p -> toProductVO(p), Collectors.toList())));

        // 批量查询订单信息
        List<Long> orderIdsForBatch = result.getRecords().stream()
                .map(ProductionRecordEntity::getOrderId).distinct().collect(Collectors.toList());
        java.util.Map<Long, OrderMainEntity> orderMap = orderMainMapper.selectList(
                new LambdaQueryWrapper<OrderMainEntity>().in(OrderMainEntity::getId, orderIdsForBatch))
                .stream().collect(Collectors.toMap(OrderMainEntity::getId, o -> o, (a, b) -> a));

        var packages = ProductionDisplay.packages(designPackageMapper, result.getRecords());

        // 批量查询生产员姓名（producerId → realName）
        java.util.Set<Long> producerIds = orderMap.values().stream()
                .filter(o -> o.getProducerId() != null)
                .map(OrderMainEntity::getProducerId).collect(Collectors.toSet());
        java.util.Map<Long, String> producerNameMap = producerIds.isEmpty()
                ? java.util.Collections.emptyMap()
                : userMapper.selectList(new LambdaQueryWrapper<UserEntity>().in(UserEntity::getId, producerIds))
                        .stream().collect(Collectors.toMap(UserEntity::getId, UserEntity::getRealName, (a, b) -> a));

        List<Long> unclaimedOrders = result.getRecords().stream()
                .filter(card -> FlowStatusEnum.DESIGN_COMPLETED.getValue().equals(card.getStatus()))
                .map(ProductionRecordEntity::getOrderId).distinct().toList();
        Set<Long> pausedOrders = unclaimedOrders.isEmpty() ? Set.of()
                : Set.copyOf(modificationApplies.activePrintCancellationOrderIds(unclaimedOrders));
        return result.convert(e -> {
            ProductionRecordVO vo = new ProductionRecordVO();
            BeanUtil.copyProperties(e, vo);
            vo.setClaimPausedByPrintCancellation(FlowStatusEnum.DESIGN_COMPLETED.getValue().equals(e.getStatus())
                    && pausedOrders.contains(e.getOrderId()));
            // 临时兼容：生产列表“生产结束时间”列仍绑定 postProcessingEndTime，现阶段改为展示打印完成时间。
            // 仅覆盖列表 VO，实体中的真实后处理结束时间及其他接口语义保持不变。
            vo.setPostProcessingEndTime(e.getPrintFinishTime());
            fillCurrentProcessName(vo);
            vo.setProducts(productMap.getOrDefault(e.getId(), java.util.Collections.emptyList()));
            OrderMainEntity order = orderMap.get(e.getOrderId());
            vo.setOrderCode(ProductionDisplay.code(order));
            vo.setProductName(DesignDisplayFiles.fileName(order, e.getProductName()));
            vo.setDesignPackageCode(DesignDisplayFiles.packageCode(order, packages.get(e.getDesignPackageId())));
            vo.getProducts().forEach(p -> ProductionDisplay.projectNames(p, order));
            vo.setProvideUdi(e.resolveProvideUdi(order));
            if (order != null) {
                vo.setPublicOrderCode(order.getPublicOrderCode());
                vo.setOrderStatus(order.getStatus());
                vo.setOrderPhase(order.getPhase());
                vo.setOrgName(order.getOrgName());
                vo.setOperatorName(order.getOperatorName());
                vo.setOperatorPhone(order.getOperatorPhone());
                vo.setAreaName(order.getAreaName());
                vo.setFullAreaName(order.getFullAreaName());
                vo.setOperatorDeptName(order.getOperatorDeptName());
                vo.setPatientAge(order.getPatientAge());
                vo.setPatientGender(order.getPatientGender());
                vo.setPostalAddress(order.getPostalAddress());
                vo.setDesignerName(order.getDesignerName());
                vo.setEstimatedCost(order.getEstimatedCost());
                vo.setActualCompleteTime(order.getActualCompleteTime());
                if (order.getProducerId() != null) {
                    vo.setProducerName(producerNameMap.get(order.getProducerId()));
                }
            }
            fillStatusColors(vo);
            return vo;
        });
    }

    private String packageDownloadUrl(DesignPackageEntity pkg, OrderMainEntity order) {
        String name = DesignDisplayFiles.packageName(order, pkg);
        if (StrUtil.isBlank(name)) throw new BusinessException("数据包缺少可用的展示编号");
        String url = displayFile(pkg.getFileUrl(), pkg.getFileId(), name, order, false).getDownloadUrl();
        if (StrUtil.isBlank(url)) throw new BusinessException("无法生成数据包下载链接");
        return url;
    }

    private FileVO displayFile(String raw, String fileId, String name, OrderMainEntity order, boolean preview) {
        FileVO file = new FileVO();
        file.setFileName(name);
        if (order == null || StrUtil.isBlank(raw) || StrUtil.isBlank(name)) return file;
        String projected = OrderFileDisplay.url(fileService, raw, fileId, name, order.getOrderCode());
        if (Objects.equals(raw, projected)) {
            String signed = fileService.generateDownloadUrl(raw, name);
            file.setDownloadUrl(StrUtil.isBlank(signed) ? fileService.createDisplayUrl(fileId, raw, name)
                    : OrderFileDisplay.downloadLink(fileService, signed, raw, fileId, name, order.getOrderCode()));
        } else {
            file.setDownloadUrl(projected);
        }
        file.setFileUrl(preview ? OrderFileDisplay.preview(fileService, raw, fileId, name, order.getOrderCode()) : file.getDownloadUrl());
        return file;
    }

    private LocalDateTime toExclusiveEndTime(LocalDateTime endTime) {
        return endTime == null ? null : endTime.toLocalDate().plusDays(1).atStartOfDay();
    }

    private void fillStatusColors(ProductionRecordVO vo) {
        vo.setStatusColor(flowStatusColorResolver.getColor(vo.getStatus()));
        vo.setOrderStatusColor(flowStatusColorResolver.getColor(vo.getOrderStatus()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public String downloadDataPackage(Long recordId) {
        // 首次认领和申请、审批共用锁顺序。定位查询只取父单 ID，决策用锁后的当前读。
        Long orderId = baseMapper.findOrderIdForCard(recordId);
        if (orderId == null) throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        OrderMainEntity order = orderMainMapper.selectByIdForUpdate(orderId);
        if (order == null) throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        boolean paused = modificationApplies.hasActivePrintCancellation(orderId);
        ProductionRecordEntity record = baseMapper.selectByIdForUpdate(recordId);
        if (record == null || !orderId.equals(record.getOrderId())) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }

        Long designPackageId = record.getDesignPackageId();
        DesignPackageEntity designPackage = designPackageMapper.selectById(designPackageId);
        if (designPackage == null || !orderId.equals(designPackage.getOrderId())) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_PACKAGE_NOT_FOUND);
        }

        // 首次下载负责认领流转卡；已进入生产阶段的记录仅返回文件地址，允许重复下载。
        // 后续下载不能再次覆盖生产员、加工中心或订单处理人，也不能重复触发状态流转和认领通知。
        if (NORMAL_PRODUCTION_STATUSES.contains(record.getStatus())
                && !FlowStatusEnum.DESIGN_COMPLETED.getValue().equals(record.getStatus())) {
            if (!sessionPermissions().contains("manufacture:Download")
                    || !currentCardScope(record.getOrderId()).includes(record)) {
                throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
            }
            log.info("重复下载设计数据包，跳过流转卡认领: recordId={}, designPackageId={}, status={}",
                    recordId, designPackageId, record.getStatus());
            return packageDownloadUrl(designPackage, order);
        }


        // 回写订单操作人和加工中心信息（当前生产员）
        Long userId = StpUtil.getLoginIdAsLong();
        UserEntity currentUser = userMapper.selectById(userId);
        if (currentUser == null) {
            log.warn("接单失败，当前用户不存在: recordId={}, userId={}", recordId, userId);
            throw new BusinessException(ErrorCodeEnum.USER_NOT_FOUND);
        }
        if (!isClaimRole(currentUser) || !sessionPermissions().contains("manufacture:Download")
                || (record.getProcessingCenterId() != null && !Objects.equals(record.getProcessingCenterId(), currentUser.getCenterId()))) {
            throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        }
        if (currentUser.getCenterId() == null || StrUtil.isBlank(currentUser.getCenterName())) {
            log.warn("接单失败，生产员未绑定有效生产中心: recordId={}, userId={}, centerId={}, centerName={}",
                    recordId, userId, currentUser.getCenterId(), currentUser.getCenterName());
            throw new BusinessException(ErrorCodeEnum.PROCESSING_CENTER_NOT_FOUND);
        }
        if (paused && FlowStatusEnum.DESIGN_COMPLETED.getValue().equals(record.getStatus())) {
            throw new BusinessException("取消本地打印申请待审核，暂停首次认领");
        }
        String realName = currentUser.getRealName();

        // 更新本条流转卡状态和生产员信息：DESIGN_COMPLETED → PENDING_PRINT（幂等）
        int updated = baseMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ProductionRecordEntity>()
                .eq(ProductionRecordEntity::getId, recordId)
                .eq(ProductionRecordEntity::getStatus, FlowStatusEnum.DESIGN_COMPLETED.getValue())
                .set(ProductionRecordEntity::getStatus, FlowStatusEnum.PENDING_PRINT.getValue())
                .set(ProductionRecordEntity::getProducerId, userId)
                .set(ProductionRecordEntity::getProducerName, realName)
                .set(ProductionRecordEntity::getProcessingCenterId, currentUser.getCenterId())
                .set(ProductionRecordEntity::getProcessingCenterName, currentUser.getCenterName()));

        // 条件认领必须恰好更新一行，否则按已认领处理，不能继续修改订单
        if (updated != 1) {
            log.warn("流转卡认领失败: recordId={}, userId={}, updated={}", recordId, userId, updated);
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_ALREADY_CLAIMED);
        }

        // 订单归属加工中心：首次下载时确定（使用条件更新保证幂等）
        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<OrderMainEntity> updateWrapper =
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<>();
        updateWrapper.eq(OrderMainEntity::getId, order.getId())
            .isNull(OrderMainEntity::getCenterId)  // 仅在未分配时更新
            .set(OrderMainEntity::getCenterId, currentUser.getCenterId())
            .set(OrderMainEntity::getCenterName, currentUser.getCenterName())
            .set(OrderMainEntity::getCurrentHandlerId, userId)
            .set(OrderMainEntity::getCurrentHandlerName, realName)
            .set(OrderMainEntity::getProducerId, userId);

        int orderUpdated = orderMainMapper.update(null, updateWrapper);
        if (orderUpdated > 0) {
            log.info("订单归属加工中心: orderId={}, centerId={}, centerName={}, producerId={}",
                order.getId(), currentUser.getCenterId(), currentUser.getCenterName(), userId);
        } else {
            // 订单已有加工中心，不覆盖既有归属，仅更新操作人信息
            OrderMainEntity orderUpdate = new OrderMainEntity();
            orderUpdate.setId(order.getId());
            orderUpdate.setCurrentHandlerId(userId);
            orderUpdate.setCurrentHandlerName(realName);
            orderUpdate.setProducerId(userId);
            orderMainMapper.updateById(orderUpdate);
            log.info("订单已归属其他加工中心，仅更新操作人: orderId={}, producerId={}", order.getId(), userId);
        }

        log.info("下载设计数据包，流转卡推进到待打印: recordId={}, orderId={}, designPackageId={}, producerId={}",
            recordId, order.getId(), designPackageId, userId);

        String downloadUrl = packageDownloadUrl(designPackage, order);
        // 发布流转卡认领事件
        if (record != null) {
            eventPublisher.publishEvent(new ProductionCardClaimedEvent(this, record.getId(), userId, realName));
        }

        // 聚合逻辑：检查是否所有流转卡都已下载，如果是则通过状态机推进订单状态
        if (order.getStatus().equals(FlowStatusEnum.DESIGN_COMPLETED.getValue())) {
            if (record.getBatchId() == null) {
                triggerFlowIfAllReach(order.getId(), FlowStatusEnum.PENDING_PRINT.getValue(),
                        FlowActionEnum.DOWNLOAD_DATA_PACKAGE);
            } else {
                triggerFlowIfAllReach(order.getId(), record.getBatchId(), FlowStatusEnum.PENDING_PRINT.getValue(),
                        FlowActionEnum.DOWNLOAD_DATA_PACKAGE);
            }
        }

        return downloadUrl;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void triggerFlowIfAllReach(Long orderId, Integer requiredStatus, FlowActionEnum action) {
        triggerFlowIfAllReach(orderId, null, requiredStatus, action);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void triggerFlowIfAllReach(Long orderId, Long batchId, Integer requiredStatus, FlowActionEnum action) {
        ProductionScope scope = productionScope(orderId, batchId);
        if (scope == null) {
            log.info("订单存在追加设计数据包，跳过非当前投产批次的流转卡聚合推进: orderId={}", orderId);
            return;
        }
        long totalActive = count(scope.query()
                .notIn(ProductionRecordEntity::getStatus,
                        FlowStatusEnum.PRINT_FAILED.getValue(),
                        FlowStatusEnum.REWORK.getValue(),
                        FlowStatusEnum.CANCELLED.getValue()));
        if (totalActive == 0) {
            return;
        }
        // 非医疗打印可跨阶段进入质检。多卡并行时，本事务的快照也可能尚未看见另一张卡已完成。
        if (totalActive > 1 || action == FlowActionEnum.COMPLETE_PRINT) {
            eventPublisher.publishEvent(new ProductionProgressReconciler.CardsAdvanced(orderId, batchId));
        }
        List<Integer> reachedStatuses = getReachedOrBeyondStatuses(requiredStatus);
        long reachedCount = count(scope.query()
                .in(ProductionRecordEntity::getStatus, reachedStatuses));
        if (totalActive == reachedCount) {
            try {
                triggerFlowAndSync(orderId, action);
                log.info("聚合条件满足，触发Flow: orderId={}, requiredStatus={}, action={}", orderId, requiredStatus, action);
            } catch (BusinessException e) {
                log.info("Flow状态流转被拒绝（可能已被并发触发）: orderId={}, action={}, reason={}", orderId, action, e.getMessage(), e);
            }
        } else {
            log.info("聚合条件未满足，暂不触发Flow: orderId={}, requiredStatus={}, active={}, reached={}",
                    orderId, requiredStatus, totalActive, reachedCount);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void triggerFlowIfAllExact(Long orderId, Integer exactStatus, FlowActionEnum action) {
        triggerFlowIfAllExact(orderId, null, exactStatus, action);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void triggerFlowIfAllExact(Long orderId, Long batchId, Integer exactStatus, FlowActionEnum action) {
        ProductionScope scope = productionScope(orderId, batchId);
        if (scope == null) {
            log.info("订单存在追加设计数据包，跳过非当前投产批次的流转卡精确聚合推进: orderId={}", orderId);
            return;
        }
        long totalActive = count(scope.query()
                .notIn(ProductionRecordEntity::getStatus,
                        FlowStatusEnum.PRINT_FAILED.getValue(),
                        FlowStatusEnum.REWORK.getValue(),
                        FlowStatusEnum.CANCELLED.getValue()));
        if (totalActive == 0) {
            return;
        }
        long matchCount = count(scope.query()
                .eq(ProductionRecordEntity::getStatus, exactStatus));
        if (totalActive == matchCount) {
            try {
                triggerFlowAndSync(orderId, action);
                log.info("聚合条件满足（精确匹配），触发Flow: orderId={}, exactStatus={}, action={}", orderId, exactStatus, action);
            } catch (BusinessException e) {
                log.info("Flow状态流转被拒绝（可能已被并发触发）: orderId={}, action={}, reason={}", orderId, action, e.getMessage(), e);
            }
        } else {
            log.info("聚合条件未满足，暂不触发Flow: orderId={}, exactStatus={}, active={}, matched={}",
                    orderId, exactStatus, totalActive, matchCount);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reconcileOrderProductionStatus(Long orderId) {
        reconcileOrderProductionStatus(orderId, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reconcileOrderProductionStatus(Long orderId, Long batchId) {
        if (orderId == null) {
            return;
        }
        ProductionScope scope = productionScope(orderId, batchId);
        if (scope == null) {
            log.info("订单存在追加设计数据包，跳过非当前投产批次的流转卡状态补偿: orderId={}", orderId);
            return;
        }
        OrderMainEntity order = orderMainMapper.selectById(orderId);
        if (order == null || order.getStatus() == null) {
            return;
        }

        List<ProductionRecordEntity> activeRecords = list(scope.query()).stream()
                .filter(card -> isActiveNormalProductionStatus(card.getStatus())).toList();
        Integer targetStatus = activeRecords.stream()
                .map(ProductionRecordEntity::getStatus)
                .min(Comparator.comparingInt(NORMAL_PRODUCTION_STATUSES::indexOf))
                .orElse(null);
        if (targetStatus == null) {
            log.info("订单无有效生产流转卡，跳过状态补偿: orderId={}", orderId);
            return;
        }

        int currentIndex = NORMAL_PRODUCTION_STATUSES.indexOf(order.getStatus());
        int targetIndex = NORMAL_PRODUCTION_STATUSES.indexOf(targetStatus);
        if (currentIndex < 0 || targetIndex < 0) return;
        if (targetStatus >= FlowStatusEnum.QC_IN_PROGRESS.getValue()) {
            recordProductionEndTime(order, activeRecords);
        }
        if (currentIndex >= targetIndex) {
            return;
        }

        while (currentIndex < targetIndex) {
            Integer nextStatus = NORMAL_PRODUCTION_STATUSES.get(currentIndex + 1);
            FlowActionEnum action = ACTION_TO_REACH_STATUS.get(nextStatus);
            if (action == null) {
                log.warn("订单状态补偿缺少Flow动作，停止补偿: orderId={}, currentStatus={}, targetStatus={}, nextStatus={}",
                        orderId, order.getStatus(), targetStatus, nextStatus);
                return;
            }
            Integer advancedStatus = triggerFlowAndSyncSafely(orderId, action);
            int advancedIndex = NORMAL_PRODUCTION_STATUSES.indexOf(advancedStatus == null ? -1 : advancedStatus);
            if (advancedIndex <= currentIndex) {
                log.info("订单状态补偿中止: orderId={}, action={}, nextStatus={}, aggregateTargetStatus={}",
                        orderId, action, nextStatus, targetStatus);
                return;
            }
            currentIndex = advancedIndex;
            log.info("订单状态补偿触发Flow成功: orderId={}, action={}, nextStatus={}, aggregateTargetStatus={}",
                    orderId, action, nextStatus, targetStatus);
        }
    }

    /** 主单生产结束时间取本次所有有效卡实际进入质检的最晚时间。 */
    private void recordProductionEndTime(OrderMainEntity order, List<ProductionRecordEntity> cards) {
        LocalDateTime lastFinished = null;
        for (ProductionRecordEntity card : cards) {
            LocalDateTime finished = ProductionConstants.ORDER_TYPE_NON_MEDICAL.equals(card.getOrderType())
                    ? card.getPrintFinishTime() : card.getPostProcessingEndTime();
            if (finished == null) return;
            if (lastFinished == null || finished.isAfter(lastFinished)) lastFinished = finished;
        }
        if (lastFinished != null && (order.getProductionEndTime() == null || lastFinished.isAfter(order.getProductionEndTime()))) {
            LocalDateTime finish = lastFinished;
            orderMainMapper.update(null, new LambdaUpdateWrapper<OrderMainEntity>()
                    .eq(OrderMainEntity::getId, order.getId()).and(time -> time.isNull(OrderMainEntity::getProductionEndTime)
                            .or().lt(OrderMainEntity::getProductionEndTime, finish))
                    .set(OrderMainEntity::getProductionEndTime, lastFinished));
        }
    }

    private record ProductionScope(Long orderId, boolean includeOriginal, List<Long> batchIds) {
        LambdaQueryWrapper<ProductionRecordEntity> query() {
            var query = new LambdaQueryWrapper<ProductionRecordEntity>().eq(ProductionRecordEntity::getOrderId, orderId);
            if (!includeOriginal) {
                return query.in(ProductionRecordEntity::getBatchId, batchIds);
            }
            if (batchIds.isEmpty()) {
                return query.isNull(ProductionRecordEntity::getBatchId);
            }
            return query.and(w -> w.isNull(ProductionRecordEntity::getBatchId).or().in(ProductionRecordEntity::getBatchId, batchIds));
        }
    }

    private ProductionScope productionScope(Long orderId, Long batchId) {
        // 与设计交接串行。锁定读可在较早开始的生产事务内看到刚交接的新批次。
        orderMainMapper.selectByIdForUpdate(orderId);
        if (baseMapper.hasPendingLaterPackage(orderId)) return null;
        Long latestAppend = baseMapper.selectLatestDispatchedAppendId(orderId);
        if (latestAppend != null) {
            return latestAppend.equals(batchId) ? new ProductionScope(orderId, false, List.of(latestAppend)) : null;
        }
        List<Long> initialBatches = baseMapper.selectInitialDesignBatchIds(orderId);
        if (batchId != null && !initialBatches.contains(batchId)) return null;
        return new ProductionScope(orderId, true, initialBatches);
    }

    /** 返回已达到或超过指定状态的所有状态码（状态机单向推进） */
    private List<Integer> getReachedOrBeyondStatuses(Integer requiredStatus) {
        int idx = NORMAL_PRODUCTION_STATUSES.indexOf(requiredStatus);
        if (idx < 0) {
            return List.of(requiredStatus);
        }
        return NORMAL_PRODUCTION_STATUSES.subList(idx, NORMAL_PRODUCTION_STATUSES.size());
    }

    private boolean isActiveNormalProductionStatus(Integer status) {
        if (status == null) {
            return false;
        }
        if (FlowStatusEnum.PRINT_FAILED.getValue().equals(status)
                || FlowStatusEnum.REWORK.getValue().equals(status)
                || FlowStatusEnum.CANCELLED.getValue().equals(status)) {
            return false;
        }
        return NORMAL_PRODUCTION_STATUSES.contains(status);
    }

    @Override
    public String generateBatchNo(Long recordId) {
        ProductionRecordEntity record = getById(recordId);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        // 预览生成，不写库
        return codeGeneratorService.generate(ProductionConstants.PRODUCTION_BATCH_NO);
    }

    /** 提交生产批号和原材料批号，写入流转卡 */
    @Override
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void submitBatchNo(Long recordId, SubmitBatchNoDTO dto) {
        ProductionRecordEntity record = getById(recordId);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        record.setMaterialBatchNo(dto.getMaterialBatchNo());
        record.setContentUpdateTime(nextContentUpdateTime(record.getContentUpdateTime()));
        updateById(record);
        log.info("提交原材料批号: recordId={}, productionBatchNoIgnored={}, materialBatchNo={}",
                recordId, dto.getProductionBatchNo(), dto.getMaterialBatchNo());
    }

    /** 获取流转卡的设备配置信息（已分配的打印机编号、名称等） */
    @Override
    public DeviceConfigVO getDeviceConfig(Long recordId) {
        ProductionRecordEntity record = getById(recordId);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        DeviceConfigVO vo = new DeviceConfigVO();
        BeanUtil.copyProperties(record, vo);
        ProductionProcessEntity printProcess = processMapper.selectOne(
                new LambdaQueryWrapper<ProductionProcessEntity>()
                        .eq(ProductionProcessEntity::getProductionRecordId, recordId)
                        .eq(ProductionProcessEntity::getProcessType, ProcessTypeEnum.PRINT.getCode()));
        if (printProcess != null) {
            vo.setPrintParams(printProcess.getProcessParams());
        }
        return vo;
    }

    /** 按加工中心分组返回打印机列表；生产员只能看到自己绑定加工中心的设备 */
    @Override
    public List<ProcessingCenterPrintersVO> listPrinters() {
        // 1. 获取当前登录用户
        Long userId = StpUtil.getLoginIdAsLong();
        UserEntity currentUser = userMapper.selectById(userId);

        // 2. 查询设备列表（根据角色权限过滤）
        List<DeviceEntity> devices;
        if (RoleCodeEnum.PRODUCTION_WORKER.getCode().equals(currentUser.getRoleCode())) {
            // 生产员：只查询自己绑定的加工中心下的设备
            if (currentUser.getCenterId() == null) {
                log.warn("生产员未绑定加工中心: userId={}", userId);
                return Collections.emptyList();
            }
            devices = deviceMapper.selectList(new LambdaQueryWrapper<DeviceEntity>()
                .eq(DeviceEntity::getDeviceType, DeviceTypeEnum.PRINTER_SLA.getCode())
                .eq(DeviceEntity::getCenterId, currentUser.getCenterId())
                .eq(DeviceEntity::getIsDeleted, StatusConstants.NO));
        } else {
            // 其他角色：查询所有打印机
            devices = deviceMapper.selectList(
                new LambdaQueryWrapper<DeviceEntity>()
                    .eq(DeviceEntity::getDeviceType, DeviceTypeEnum.PRINTER_SLA.getCode())
                    .eq(DeviceEntity::getIsDeleted, StatusConstants.NO));
        }

        // 3. 按打印机物理状态统一转换为 PrinterVO
        Map<Long, PrinterVO> printerById = printerAvailabilityService.toPrinterVOsIgnoringConnection(devices).stream()
            .collect(Collectors.toMap(PrinterVO::getId, vo -> vo));
        Map<Long, List<PrinterVO>> centerPrintersMap = devices.stream()
            .collect(Collectors.groupingBy(
                DeviceEntity::getCenterId,
                Collectors.mapping(d -> printerById.get(d.getId()), Collectors.toList())
            ));

        // 4. 构建返回结果（保留加工中心名称）
        Map<Long, String> centerNameMap = devices.stream()
            .collect(Collectors.toMap(
                DeviceEntity::getCenterId,
                DeviceEntity::getCenterName,
                (v1, v2) -> v1
            ));

        return centerPrintersMap.entrySet().stream()
            .map(entry -> {
                ProcessingCenterPrintersVO vo = new ProcessingCenterPrintersVO();
                vo.setCenterId(entry.getKey());
                vo.setCenterName(centerNameMap.get(entry.getKey()));
                vo.setPrinters(entry.getValue());
                return vo;
            })
            .sorted(Comparator.comparing(ProcessingCenterPrintersVO::getCenterId))
            .collect(Collectors.toList());
    }

    /** 返回权限范围内打印机是否被其他流转卡占用的快照。 */
    @Override
    public PrinterOccupationVO getPrinterOccupation(Long recordId, Long deviceId) {
        ProductionRecordEntity record = baseMapper.selectById(recordId);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        DeviceEntity device = deviceMapper.selectById(deviceId);
        if (device == null) {
            throw new BusinessException(ErrorCodeEnum.PRINT_DEVICE_NOT_FOUND);
        }
        if (!Objects.equals(DeviceTypeEnum.PRINTER_SLA.getCode(), device.getDeviceType())) {
            throw new BusinessException(ErrorCodeEnum.DEVICE_TYPE_MISMATCH);
        }

        Long userId = StpUtil.getLoginIdAsLong();
        UserEntity currentUser = userMapper.selectById(userId);
        validateDeviceOperationAccess(currentUser, record, device);

        return new PrinterOccupationVO(
                printerDeviceUsageChecker.isInUseByOtherRecord(deviceId, recordId));
    }

    /** 为流转卡分配打印机；校验流转卡状态为待打印、设备在线且空闲，同步更新打印工序记录 */
    @Override
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void assignDevice(Long recordId, AssignDeviceDTO dto) {
        // 始终按“设备 -> 流转卡”顺序加锁，锁设备后再查询实时占用。
        DeviceEntity device = deviceMapper.selectByIdForUpdate(dto.getDeviceId());
        if (device == null) {
            throw new BusinessException(ErrorCodeEnum.PRINT_DEVICE_NOT_FOUND);
        }
        printerAvailabilityService.requireAvailable(device);

        ProductionRecordEntity record = baseMapper.selectByIdForUpdate(recordId);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        validateRecordCanAssignDevice(record);

        Long userId = StpUtil.getLoginIdAsLong();
        com.yigongbao.module.system.user.entity.UserEntity currentUser = userMapper.selectById(userId);
        validateDeviceOperationAccess(currentUser, record, device);

        boolean occupied = printerDeviceUsageChecker.isInUseByOtherRecord(device.getId(), recordId);
        if (occupied && !Boolean.TRUE.equals(dto.getConfirmOccupied())) {
            throw new BusinessException(ErrorCodeEnum.PRINTER_OCCUPIED_CONFIRM_REQUIRED);
        }

        saveProductWeights(recordId, dto.getProductWeights());

        LocalDate assignmentDate = LocalDate.now();
        String productionBatchNo = assignmentDate.format(DateTimeFormatter.ofPattern("yyMMdd"));
        record.setProductionBatchNo(productionBatchNo);
        record.setPrintDeviceId(device.getId());
        record.setPrintDeviceCode(device.getDeviceId());
        record.setPrintDeviceName(device.getDeviceName());
        record.setStatus(FlowStatusEnum.PENDING_PRINT.getValue());
        if (dto.getMaterial() != null) {
            record.setMaterial(dto.getMaterial());
        }
        record.setContentUpdateTime(nextContentUpdateTime(record.getContentUpdateTime()));
        updateById(record);
        String realName = currentUser != null ? currentUser.getRealName() : null;
        int processUpdated = processMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ProductionProcessEntity>()
                .eq(ProductionProcessEntity::getProductionRecordId, recordId)
                .eq(ProductionProcessEntity::getProcessType, ProcessTypeEnum.PRINT.getCode())
                .set(ProductionProcessEntity::getDeviceId, device.getId())
                .set(ProductionProcessEntity::getDeviceNo, device.getDeviceId())
                .set(ProductionProcessEntity::getDeviceName, device.getDeviceName())
                .set(ProductionProcessEntity::getOperatorId, userId)
                .set(ProductionProcessEntity::getOperatorName, realName)
                .set(dto.getPrintParams() != null, ProductionProcessEntity::getProcessParams, dto.getPrintParams()));

        if (processUpdated != 1) {
            throw new BusinessException(ErrorCodeEnum.RECORD_STATUS_ABNORMAL,
                    "打印工序记录缺失或重复，无法分配设备");
        }

        // 累加设备当日上机次数并生成正式产品编号
        Integer usageCount = deviceUsageCounterService.incrementAndGet(device.getId(), assignmentDate);
        productNumberService.generateFormalNumbers(recordId, device.getId(), usageCount);

        log.info("分配打印设备并生成产品编号: recordId={}, deviceId={}, deviceNo={}, usageCount={}",
            recordId, device.getId(), device.getDeviceId(), usageCount);
    }

    private void validateRecordCanAssignDevice(ProductionRecordEntity record) {
        if (!FlowStatusEnum.PENDING_PRINT.getValue().equals(record.getStatus())) {
            throw new BusinessException(ErrorCodeEnum.RECORD_STATUS_NOT_ALLOW_ASSIGN_DEVICE);
        }
        if (record.getPrintDeviceId() != null) {
            throw new BusinessException(ErrorCodeEnum.RECORD_DEVICE_ALREADY_ASSIGNED);
        }
    }

    /** 撤销待打印流转卡的整次打印设备配置提交，使设备可重新分配。 */
    @Override
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void releaseDevice(Long recordId) {
        ProductionRecordEntity record = baseMapper.selectByIdForUpdate(recordId);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        if (!FlowStatusEnum.PENDING_PRINT.getValue().equals(record.getStatus())) {
            throw new BusinessException(ErrorCodeEnum.RECORD_STATUS_NOT_ALLOW_RELEASE_DEVICE);
        }
        Long userId = StpUtil.getLoginIdAsLong();
        UserEntity currentUser = userMapper.selectById(userId);
        validateDeviceOperationAccess(currentUser, record, null);

        Long releasedDeviceId = record.getPrintDeviceId();
        String releasedDeviceCode = record.getPrintDeviceCode();
        java.time.LocalDateTime now = nextContentUpdateTime(record.getContentUpdateTime());
        int updated = baseMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ProductionRecordEntity>()
                .eq(ProductionRecordEntity::getId, recordId)
                .eq(ProductionRecordEntity::getStatus, FlowStatusEnum.PENDING_PRINT.getValue())
                .set(ProductionRecordEntity::getPrintDeviceId, null)
                .set(ProductionRecordEntity::getPrintDeviceCode, null)
                .set(ProductionRecordEntity::getPrintDeviceName, null)
                .set(ProductionRecordEntity::getMaterial, null)
                .set(ProductionRecordEntity::getContentUpdateTime, now));
        if (updated == 0) {
            throw new BusinessException(ErrorCodeEnum.RECORD_STATUS_NOT_ALLOW_RELEASE_DEVICE);
        }

        int releasedProcessUpdated = processMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ProductionProcessEntity>()
                .eq(ProductionProcessEntity::getProductionRecordId, recordId)
                .eq(ProductionProcessEntity::getProcessType, ProcessTypeEnum.PRINT.getCode())
                .set(ProductionProcessEntity::getDeviceId, null)
                .set(ProductionProcessEntity::getDeviceNo, null)
                .set(ProductionProcessEntity::getDeviceName, null)
                .set(ProductionProcessEntity::getProcessParams, null)
                .set(ProductionProcessEntity::getOperatorId, null)
                .set(ProductionProcessEntity::getOperatorName, null));
        if (releasedProcessUpdated != 1) {
            throw new BusinessException(ErrorCodeEnum.RECORD_STATUS_ABNORMAL,
                    "打印工序记录缺失或重复，无法释放设备配置");
        }

        productMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ProductionProductEntity>()
                .eq(ProductionProductEntity::getProductionRecordId, recordId)
                .set(ProductionProductEntity::getProductNo, null)
                .set(ProductionProductEntity::getWeight, null));

        log.info("强制释放打印设备配置: recordId={}, releasedDeviceId={}, releasedDeviceCode={}",
                recordId, releasedDeviceId, releasedDeviceCode);
    }

    private void validateDeviceOperationAccess(UserEntity currentUser,
                                               ProductionRecordEntity record,
                                               DeviceEntity device) {
        if (currentUser == null || !DEVICE_OPERATION_ROLES.contains(currentUser.getRoleCode())) {
            log.warn("用户无权操作流转卡打印设备: userId={}, roleCode={}, recordId={}",
                    currentUser != null ? currentUser.getId() : null,
                    currentUser != null ? currentUser.getRoleCode() : null,
                    record.getId());
            throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        }
        if (RoleCodeEnum.ADMIN.getCode().equals(currentUser.getRoleCode())
                || RoleCodeEnum.COMPANY_ADMIN.getCode().equals(currentUser.getRoleCode())) {
            return;
        }
        OrderMainEntity order = orderMainMapper.selectById(record.getOrderId());
        if (currentUser.getCenterId() == null || order == null
                || !Objects.equals(currentUser.getCenterId(), order.getCenterId())
                || (device != null && !Objects.equals(currentUser.getCenterId(), device.getCenterId()))) {
            log.warn("生产角色尝试操作其他加工中心的流转卡或设备: userId={}, userCenterId={}, recordId={}, orderId={}, deviceId={}, deviceCenterId={}",
                    currentUser.getId(), currentUser.getCenterId(), record.getId(), record.getOrderId(),
                    device != null ? device.getId() : null,
                    device != null ? device.getCenterId() : null);
            throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        }
    }

    /** 校验并保存当前流转卡下所有生产产品的重量，单位：克 */
    private void saveProductWeights(Long recordId, List<AssignProductWeightDTO> requests) {
        if (requests == null || requests.isEmpty()) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "产品重量列表不能为空");
        }

        List<ProductionProductEntity> products = productMapper.selectList(
                new LambdaQueryWrapper<ProductionProductEntity>()
                        .eq(ProductionProductEntity::getProductionRecordId, recordId));
        if (products == null || products.isEmpty()) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "流转卡关联产品不能为空");
        }

        Map<Long, ProductionProductEntity> productMap = products.stream()
                .collect(Collectors.toMap(ProductionProductEntity::getId, product -> product));
        Set<Long> submittedProductIds = new HashSet<>();
        for (AssignProductWeightDTO request : requests) {
            if (request == null || request.getProductId() == null) {
                throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "产品ID不能为空");
            }
            if (!submittedProductIds.add(request.getProductId())) {
                throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "产品重量不能重复提交");
            }

            ProductionProductEntity product = productMap.get(request.getProductId());
            if (product == null) {
                throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "产品不属于当前流转卡");
            }

            BigDecimal weight = request.getWeight();
            if (weight != null) {
                if (weight.signum() < 0) {
                    throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "产品重量不能小于0克");
                }
                if (weight.scale() > 2 || weight.compareTo(new BigDecimal("99999999.99")) > 0) {
                    throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "产品重量最多支持8位整数和2位小数");
                }
            }
            product.setWeight(weight);
        }

        if (submittedProductIds.size() != productMap.size()) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "必须提交当前流转卡全部产品的重量");
        }

        for (ProductionProductEntity product : products) {
            if (productMapper.updateById(product) <= 0) {
                throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "产品重量保存失败");
            }
        }
    }

    /** 将产品 Entity 转为 VO，并填充状态中文名 */
    private ProductionProductVO toProductVO(ProductionProductEntity p) {
        ProductionProductVO vo = new ProductionProductVO();
        BeanUtil.copyProperties(p, vo);
        ProductStatusEnum statusEnum = java.util.Arrays.stream(ProductStatusEnum.values())
                .filter(e -> e.getCode().equals(p.getStatus()))
                .findFirst().orElse(null);
        vo.setStatusName(statusEnum != null ? statusEnum.getDesc() : p.getStatus());
        return vo;
    }

    /** 根据 currentProcess 枚举码填充流转卡 VO 的当前工序中文名 */
    private void fillCurrentProcessName(ProductionRecordVO vo) {
        if (vo.getCurrentProcess() == null) {
            return;
        }
        java.util.Arrays.stream(ProcessTypeEnum.values())
                .filter(e -> e.getCode().equals(vo.getCurrentProcess()))
                .findFirst()
                .ifPresent(e -> vo.setCurrentProcessName(e.getDesc()));
    }

    @Override
    public CancelPreviewVO getCancelPreview(Long recordId) {
        ProductionRecordEntity record = getById(recordId);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        OrderMainEntity order = orderMainMapper.selectById(record.getOrderId());
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }
        long totalRecordCount = count(new LambdaQueryWrapper<ProductionRecordEntity>()
                .eq(ProductionRecordEntity::getOrderId, record.getOrderId())
                .notIn(ProductionRecordEntity::getStatus,
                        FlowStatusEnum.CANCELLED.getValue(),
                        FlowStatusEnum.PRINT_FAILED.getValue()));
        CancelPreviewVO vo = new CancelPreviewVO();
        vo.setOrderId(order.getId());
        vo.setOrderCode(order.getPublicOrderCode());
        vo.setPublicOrderCode(order.getPublicOrderCode());
        vo.setTotalRecordCount((int) totalRecordCount);
        vo.setMessage(String.format("订单 %s 共有 %d 张流转卡，取消后将全部作废", StrUtil.blankToDefault(order.getPublicOrderCode(), "（缺少订单号）"), totalRecordCount));
        return vo;
    }

    /**
     * 执行 Flow 状态流转并回写 order_main
     */
    @Override
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void triggerFlowAndSync(Long orderId, FlowActionEnum action) {
        triggerFlowAndSyncSafely(orderId, action);
    }

    private Integer triggerFlowAndSyncSafely(Long orderId, FlowActionEnum action) {
        FlowOperator operator;
        try {
            Long operatorId = StpUtil.getLoginIdAsLong();
            UserEntity user = userMapper.selectById(operatorId);
            operator = FlowOperator.of(operatorId, user != null ? user.getRealName() : "system");
        } catch (Exception e) {
            operator = FlowOperator.of(0L, "system");
        }
        TransitionResult result;
        try {
            result = flowFacade.executeFlow(orderId, action, operator);
        } catch (com.yigongbao.common.exception.BusinessException e) {
            log.info("Flow状态流转被拒绝（可能已被并发触发）: orderId={}, action={}, reason={}", orderId, action, e.getMessage());
            return null;
        }
        if (result == null) {
            log.warn("Flow状态流转返回空结果，跳过订单状态回写: orderId={}, action={}", orderId, action);
            return null;
        }
        OrderMainEntity order = new OrderMainEntity();
        order.setId(orderId);
        order.setPhase(result.getTargetPhase());
        order.setStatus(result.getFinalStatus());
        // 订单完成或出库时，设置实际完成时间
        if (FlowStatusEnum.WAREHOUSE_OUT.getValue().equals(result.getFinalStatus())
                || FlowStatusEnum.COMPLETED.getValue().equals(result.getFinalStatus())) {
            order.setActualCompleteTime(java.time.LocalDateTime.now());
        }
        orderMainMapper.updateById(order);
        log.info("Flow状态流转完成: orderId={}, action={}, targetPhase={}, targetStatus={}",
                orderId, action, result.getTargetPhase(), result.getFinalStatus());
        return result.getFinalStatus();
    }

    @Override
    public FileVO generateFlowCardExcel(Long recordId) {
        log.info("生成流转卡Excel: recordId={}", recordId);

        // 直接查询数据库，避免调用 getRecordDetail 导致无限递归
        // 并行执行三个独立查询以提升性能
        java.util.concurrent.CompletableFuture<ProductionRecordEntity> recordFuture =
            java.util.concurrent.CompletableFuture.supplyAsync(() -> getById(recordId));

        java.util.concurrent.CompletableFuture<List<ProductionProductEntity>> productsFuture =
            java.util.concurrent.CompletableFuture.supplyAsync(() ->
                productMapper.selectList(new LambdaQueryWrapper<ProductionProductEntity>()
                    .eq(ProductionProductEntity::getProductionRecordId, recordId)));

        java.util.concurrent.CompletableFuture<List<ProductionProcessEntity>> processesFuture =
            java.util.concurrent.CompletableFuture.supplyAsync(() ->
                processMapper.selectList(new LambdaQueryWrapper<ProductionProcessEntity>()
                    .eq(ProductionProcessEntity::getProductionRecordId, recordId)
                    .orderByAsc(ProductionProcessEntity::getProcessOrder)));

        ProductionRecordEntity record = recordFuture.join();
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }

        OrderMainEntity order = record.getOrderId() == null
                ? null : orderMainMapper.selectById(record.getOrderId());
        Integer orderType = record.getOrderType() != null
                ? record.getOrderType() : order == null ? null : order.getOrderType();
        List<ProductionProductEntity> products = productsFuture.join();
        List<ProductionProcessEntity> processes = completeFlowCardProcesses(
                record, processesFuture.join(), orderType);
        String designerAssetNo = queryDesignerAssetNo(order);

        FlowCardExcelBuilder.BuildContext context = new FlowCardExcelBuilder.BuildContext();
        context.setRecordNo(record.getRecordNo());
        context.setVersionNo("A/1");
        DesignPackageEntity pkg = record.getDesignPackageId() == null ? null : designPackageMapper.selectById(record.getDesignPackageId());
        String packageCode = DesignDisplayFiles.packageCode(order, pkg);
        if (StrUtil.isBlank(packageCode)) throw new BusinessException("流转卡缺少可用的数据包编号");
        context.setDesignPackageCode(packageCode);
        context.setTotalProductCount(record.getTotalProductCount());
        context.setProductionBatchNo(record.getProductionBatchNo());
        context.setMaterial(record.getMaterial());
        context.setMaterialBatchNo(record.getMaterialBatchNo());
        context.setPrintStartTime(record.getPrintStartTime());
        context.setPrintFinishTime(record.getPrintFinishTime());
        context.setDesignerAssetNo(designerAssetNo);

        Map<String, java.util.concurrent.CompletableFuture<String>> fallbackDeviceNoFutures = new HashMap<>();
        processes.forEach(process -> {
            if (StrUtil.isBlank(process.getDeviceNo())
                    && !ProcessTypeEnum.PRINT.getCode().equals(process.getProcessType())) {
                submitFlowCardDeviceNoQuery(fallbackDeviceNoFutures,
                        getFlowCardDeviceType(process.getProcessType()), record.getProcessingCenterId());
            }
            if (ProcessTypeEnum.CLEAN_DRY.getCode().equals(process.getProcessType())
                    && StrUtil.isBlank(process.getSecondaryDeviceNo())) {
                submitFlowCardDeviceNoQuery(fallbackDeviceNoFutures,
                        DeviceTypeEnum.AIR_COMPRESSOR.getCode(), record.getProcessingCenterId());
            }
        });
        Map<String, String> fallbackDeviceNoCache = new HashMap<>();
        fallbackDeviceNoFutures.forEach((deviceType, future) ->
                fallbackDeviceNoCache.put(deviceType, future.join()));

        List<FlowCardExcelBuilder.ProcessInfo> processInfos = processes.stream()
            .map(p -> {
                FlowCardExcelBuilder.ProcessInfo info = new FlowCardExcelBuilder.ProcessInfo();
                info.setProcessType(p.getProcessType());
                String deviceNo = p.getDeviceNo();
                if (StrUtil.isBlank(deviceNo) && ProcessTypeEnum.PRINT.getCode().equals(p.getProcessType())) {
                    deviceNo = record.getPrintDeviceCode();
                }
                info.setDeviceNo(StrUtil.isNotBlank(deviceNo)
                        ? deviceNo
                        : fallbackDeviceNoCache.get(getFlowCardDeviceType(p.getProcessType())));
                String secondaryDeviceNo = p.getSecondaryDeviceNo();
                if (ProcessTypeEnum.CLEAN_DRY.getCode().equals(p.getProcessType())
                        && StrUtil.isBlank(secondaryDeviceNo)) {
                    secondaryDeviceNo = fallbackDeviceNoCache.get(DeviceTypeEnum.AIR_COMPRESSOR.getCode());
                }
                info.setSecondaryDeviceNo(secondaryDeviceNo);
                info.setProcessParams(p.getProcessParams());
                info.setStartTime(p.getStartTime());
                info.setEndTime(p.getEndTime());
                return info;
            })
            .collect(Collectors.toList());
        fillMissingFlowCardProcessTimes(processInfos, record.getPrintFinishTime());
        context.setProcesses(processInfos);

        Map<Long, List<String>> modelFileNames = productModelMapper.listFilesForRecord(recordId).stream()
                .collect(Collectors.groupingBy(ModelFile::productId,
                        Collectors.mapping(ModelFile::fileName, Collectors.toList())));
        List<FlowCardExcelBuilder.ProductInfo> productInfos = products.stream()
            .map(p -> {
                FlowCardExcelBuilder.ProductInfo info = new FlowCardExcelBuilder.ProductInfo();
                info.setProductNo(p.getProductNo());
                info.setProductName(DesignDisplayFiles.fileName(order, p.getProductName()));
                info.setSpecName(p.getSpecName());
                info.setMaterialName(p.getMaterialName());
                info.setColorName(p.getColorName());
                info.setFileName(DesignDisplayFiles.fileName(order, p.getFileName()));
                info.setModelFileNames(modelFileNames.getOrDefault(p.getId(), List.of()).stream()
                        .map(name -> DesignDisplayFiles.fileName(order, name)).toList());
                return info;
            })
            .collect(Collectors.toList());
        context.setProducts(productInfos);

        try {
            byte[] excelBytes = flowCardExcelBuilder.build(context);
            // 获取订单信息，添加患者姓名前缀
            String patientName = (order != null && order.getPatientName() != null) ? order.getPatientName() : "";
            String filename = patientName + "流转卡.xlsx";
            FileVO fileVO = fileService.uploadBytes(
                excelBytes, filename, com.yigongbao.common.enums.FileBizTypeEnum.INSTRUCTION_FILE.getDictCode());

            // 保存最近一次生成的文件地址和生成时间；仅用于详情展示和审计，不参与缓存判断。
            java.time.LocalDateTime now = java.time.LocalDateTime.now();
            com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ProductionRecordEntity> updateWrapper =
                new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ProductionRecordEntity>()
                    .eq(ProductionRecordEntity::getId, recordId)
                    .set(ProductionRecordEntity::getFlowCardFileUrl, fileVO.getFileUrl())
                    .set(ProductionRecordEntity::getFlowCardGenerateTime, now);
            baseMapper.update(null, updateWrapper);

            log.info("流转卡Excel生成并上传成功: recordId={}, recordNo={}, fileUrl={}",
                recordId, record.getRecordNo(), fileVO.getFileUrl());
            return OrderFileDisplay.project(fileService, fileVO, order.getOrderCode(), order.getPublicOrderCode());
        } catch (Exception e) {
            log.error("流转卡Excel生成失败: recordId={}", recordId, e);
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR);
        }
    }

    /** 数据库时间字段按秒保存，内容版本必须严格递增，避免同秒更新无法触发 Excel 刷新。 */
    private LocalDateTime nextContentUpdateTime(LocalDateTime previous) {
        LocalDateTime now = LocalDateTime.now().withNano(0);
        if (previous == null) {
            return now;
        }
        LocalDateTime normalizedPrevious = previous.withNano(0);
        return now.isAfter(normalizedPrevious) ? now : normalizedPrevious.plusSeconds(1);
    }

    private FileVO buildFlowCardFileVO(ProductionRecordEntity record, OrderMainEntity order) {
        String patientName = order != null && order.getPatientName() != null ? order.getPatientName() : "";
        return displayFile(record.getFlowCardFileUrl(), null, patientName + "流转卡.xlsx", order, true);
    }

    private void submitFlowCardDeviceNoQuery(
            Map<String, java.util.concurrent.CompletableFuture<String>> deviceNoFutures,
            String deviceType, Long processingCenterId) {
        if (StrUtil.isBlank(deviceType) || processingCenterId == null) {
            return;
        }
        deviceNoFutures.computeIfAbsent(deviceType, type ->
                java.util.concurrent.CompletableFuture.supplyAsync(
                        () -> queryFlowCardDeviceNo(processingCenterId, type)));
    }

    private String queryFlowCardDeviceNo(Long processingCenterId, String deviceType) {
        DeviceEntity device = deviceMapper.selectOne(new LambdaQueryWrapper<DeviceEntity>()
                .select(DeviceEntity::getDeviceId)
                .eq(DeviceEntity::getCenterId, processingCenterId)
                .eq(DeviceEntity::getDeviceType, deviceType)
                .eq(DeviceEntity::getIsDeleted, StatusConstants.NO)
                .last("LIMIT 1"));
        return device == null ? null : device.getDeviceId();
    }

    private String getFlowCardDeviceType(String processType) {
        if (processType == null) {
            return null;
        }
        return switch (processType) {
            case "print" -> null;
            case "wash" -> DeviceTypeEnum.WASH_CONTAINER.getCode();
            case "cure" -> DeviceTypeEnum.UV_CURING.getCode();
            case "clean_dry" -> DeviceTypeEnum.ULTRASONIC_CLEANER.getCode();
            case "pack" -> DeviceTypeEnum.SEALING_MACHINE.getCode();
            default -> null;
        };
    }

    /**
     * 旧数据或异常数据可能缺少尚未执行的工序记录。生成Excel时补齐临时工序骨架，
     * 只用于展示，不写回production_process，避免把预计信息当作真实生产记录。
     */
    private List<ProductionProcessEntity> completeFlowCardProcesses(
            ProductionRecordEntity record, List<ProductionProcessEntity> storedProcesses,
            Integer orderType) {
        List<ProductionProcessEntity> source = storedProcesses == null
                ? Collections.emptyList() : storedProcesses;
        if (orderType == null) {
            return source;
        }

        Map<String, ProductionProcessEntity> processByType = source.stream()
                .filter(Objects::nonNull)
                .filter(process -> StrUtil.isNotBlank(process.getProcessType()))
                .collect(Collectors.toMap(
                        ProductionProcessEntity::getProcessType,
                        process -> process,
                        (first, ignored) -> first));
        return ProcessTypeEnum.forProductionType(orderType).stream().map(type -> processByType.computeIfAbsent(type.getCode(), code -> {
            ProductionProcessEntity process = new ProductionProcessEntity();
            process.setProductionRecordId(record.getId());
            process.setProcessType(code);
            process.setProcessName(type.getDesc());
            process.setProcessOrder(type.getOrder());
            process.setStatus(ProcessStatusEnum.PENDING.getCode());
            return process;
        })).collect(Collectors.toList());
    }

    /** Excel展示用的后处理工序时间，始终按预计打印结束时间重新计算。 */
    private void fillMissingFlowCardProcessTimes(List<FlowCardExcelBuilder.ProcessInfo> processes,
                                                  LocalDateTime printFinishTime) {
        if (printFinishTime == null) {
            return;
        }
        Map<String, PostProcessingScheduleCalculator.TimeRange> schedule =
                PostProcessingScheduleCalculator.calculate(printFinishTime);
        processes.forEach(process -> {
            PostProcessingScheduleCalculator.TimeRange times = schedule.get(process.getProcessType());
            if (times == null) {
                return;
            }
            process.setStartTime(times.startTime());
            process.setEndTime(times.endTime());
        });
    }

    private String queryDesignerAssetNo(OrderMainEntity order) {
        if (order == null || order.getDesignerId() == null) {
            return null;
        }
        UserEntity designer = userMapper.selectById(order.getDesignerId());
        return designer != null ? designer.getAssetNumber() : null;
    }

    @Override
    public ProductionColumnConfigVO getColumnConfig() {
        try {
            Long currentUserId = StpUtil.getLoginIdAsLong();
            UserEntity user = userService.getById(currentUserId);
            if (user != null && StrUtil.isNotBlank(user.getProductionColumnSettings())) {
                try {
                    ProductionColumnConfigVO config = objectMapper.readValue(user.getProductionColumnSettings(), ProductionColumnConfigVO.class);
                    if (config != null && Integer.valueOf(ColumnConfigConstants.CURRENT_VERSION).equals(config.getVersion())) return config;
                    ProductionColumnConfigVO merged = mergeWithDefault(config, getSystemDefaultColumnConfig());
                    persistMigratedConfig(user.getId(), user.getProductionColumnSettings(), merged);
                    return merged;
                } catch (JsonProcessingException e) {
                    log.warn("解析用户生产列配置失败，降级为系统默认，userId={}", currentUserId, e);
                }
            }
        } catch (Exception e) {
            log.warn("获取当前用户信息失败，使用系统默认配置", e);
        }

        String configJson = configService.getConfigValue(SystemConfigKeyEnum.PRODUCTION_COLUMN_CONFIG.getKey());
        if (StrUtil.isBlank(configJson)) {
            log.warn("系统默认生产列配置为空");
            return new ProductionColumnConfigVO();
        }
        try {
            ProductionColumnConfigVO config = objectMapper.readValue(configJson, ProductionColumnConfigVO.class);
            return config;
        } catch (JsonProcessingException e) {
            log.error("解析系统生产列配置失败", e);
            return new ProductionColumnConfigVO();
        }
    }

    private ProductionColumnConfigVO getSystemDefaultColumnConfig() {
        String configJson = configService.getConfigValue(SystemConfigKeyEnum.PRODUCTION_COLUMN_CONFIG.getKey());
        if (StrUtil.isBlank(configJson)) return new ProductionColumnConfigVO();
        try {
            ProductionColumnConfigVO config = objectMapper.readValue(configJson, ProductionColumnConfigVO.class);
            return config;
        } catch (JsonProcessingException e) {
            log.error("解析系统生产列配置失败", e);
            return new ProductionColumnConfigVO();
        }
    }

    private ProductionColumnConfigVO mergeWithDefault(ProductionColumnConfigVO userConfig, ProductionColumnConfigVO defaultConfig) {
        if (defaultConfig == null) return userConfig;
        if (userConfig == null) return defaultConfig;
        userConfig.setColumns(ColumnConfigMergeUtil.mergeMissingColumns(userConfig.getColumns(), defaultConfig.getColumns(),
                ProductionColumnConfigVO.ColumnItemVO::getField,
                column -> { ProductionColumnConfigVO.ColumnItemVO copy = new ProductionColumnConfigVO.ColumnItemVO();
                    copy.extensions().putAll(column.extensions());
                    copy.setField(column.getField()); copy.setLabel(column.getLabel()); copy.setVisible(column.getVisible());
                    copy.setSort(column.getSort()); copy.setWidth(column.getWidth()); copy.setFixed(column.getFixed()); return copy; },
                ProductionColumnConfigVO.ColumnItemVO::getSort,
                (column, sort) -> { column.setSort(sort); return column; }));
        userConfig.setVersion(ColumnConfigConstants.CURRENT_VERSION);
        return userConfig;
    }

    private void persistMigratedConfig(Long userId, String originalJson, ProductionColumnConfigVO config) {
        if (userId == null || config == null) return;
        try {
            String migratedJson = objectMapper.writeValueAsString(config);
            userService.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<UserEntity>()
                    .eq(UserEntity::getId, userId)
                    .eq(UserEntity::getProductionColumnSettings, originalJson)
                    .set(UserEntity::getProductionColumnSettings, migratedJson));
        } catch (Exception e) {
            log.warn("回写升级后的生产列配置失败，userId={}", userId, e);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveColumnConfig(SaveProductionColumnConfigDTO dto) {
        Long currentUserId;
        try {
            currentUserId = StpUtil.getLoginIdAsLong();
        } catch (Exception e) {
            log.error("获取当前登录用户失败", e);
            throw new BusinessException(ErrorCodeEnum.UNAUTHORIZED);
        }

        UserEntity user = userService.getById(currentUserId);
        if (user == null) {
            log.error("用户不存在: userId={}", currentUserId);
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND);
        }

        ProductionColumnConfigVO configVO = new ProductionColumnConfigVO();
        configVO.extensions().putAll(dto.extensions());
        if (dto.getColumns() != null) {
            List<ProductionColumnConfigVO.ColumnItemVO> columnItems = dto.getColumns().stream()
                    .map(item -> {
                        ProductionColumnConfigVO.ColumnItemVO colVO = new ProductionColumnConfigVO.ColumnItemVO();
                        colVO.extensions().putAll(item.extensions());
                        colVO.setField(item.getField());
                        colVO.setLabel(item.getLabel());
                        colVO.setVisible(item.getVisible());
                        colVO.setSort(item.getSort());
                        colVO.setWidth(item.getWidth());
                        colVO.setFixed(item.getFixed());
                        return colVO;
                    }).collect(Collectors.toList());
            configVO.setColumns(columnItems);
        }
        configVO.retainExtensions(user.getProductionColumnSettings(),
                source -> objectMapper.readValue(source, ProductionColumnConfigVO.class));
        configVO = mergeWithDefault(configVO, getSystemDefaultColumnConfig());
        configVO.setVersion(ColumnConfigConstants.CURRENT_VERSION);

        try {
            String configJson = objectMapper.writeValueAsString(configVO);
            UserEntity patch = new UserEntity();
            patch.setId(currentUserId);
            patch.setProductionColumnSettings(configJson);
            userService.updateById(patch);
            log.info("保存生产列配置成功: userId={}", currentUserId);
        } catch (JsonProcessingException e) {
            log.error("序列化生产列配置失败: userId={}", currentUserId, e);
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR);
        }
    }

    private static final Set<String> PRODUCTION_READ_PERMISSIONS = Set.of(
            "manufacture:View", "manufacture:Flow", "manufacture:Download", "Quality", "storage:View");

    private Collection<?> sessionPermissions() {
        Object permissions = StpUtil.getSession().get("permissions");
        return permissions instanceof Collection<?> codes ? codes : List.of();
    }

    private record CardReadAccess(CardScope cards, CardScope archives) {}
    private static final CardScope ASSIGNED_CARDS = new CardScope(true, null, List.of(), false);
    private static final CardScope NO_CARDS = new CardScope(false, null, List.of(), false);

    private CardScope currentCardScope(Long orderId) {
        return currentCardAccess(orderId, false).cards();
    }

    /** 每种读取权限使用自己的数据范围，设计师查看生产卡不自动授予加工申请档案。 */
    private CardReadAccess currentCardAccess(Long orderId, boolean withArchive) {
        Long userId = StpUtil.getLoginIdAsLong();
        UserEntity user = userMapper.selectById(userId);
        if (user == null) throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        Collection<?> permissions = sessionPermissions();
        boolean productionRead = permissions.stream().anyMatch(PRODUCTION_READ_PERMISSIONS::contains);
        boolean designer = (RoleCodeEnum.DESIGNER.getCode().equals(user.getRoleCode())
                || RoleCodeEnum.DESIGNER_MANAGER.getCode().equals(user.getRoleCode())) && permissions.contains("design:View");
        boolean orderRead = permissions.contains("order:View");
        if (!productionRead && !designer && !orderRead) throw new BusinessException(ErrorCodeEnum.FORBIDDEN);

        boolean designArchive = designer && permissions.contains("design:ProcessingApplicationView");
        if (designer && (!withArchive || designArchive || (!productionRead && !orderRead))) {
            return new CardReadAccess(ASSIGNED_CARDS, designArchive ? ASSIGNED_CARDS : NO_CARDS);
        }
        boolean canClaim = permissions.contains("manufacture:Download") && isClaimRole(user)
                && user.getCenterId() != null && StrUtil.isNotBlank(user.getCenterName());
        CardScope business = businessCardScope(orderId, userId, user, productionRead, canClaim);
        return new CardReadAccess(designer ? ASSIGNED_CARDS : business, business);
    }

    /** 生产/质检/仓储按卡片中心，订单入口沿用订单自身的数据权限。 */
    private CardScope businessCardScope(Long orderId, Long userId, UserEntity user, boolean productionRead, boolean canClaim) {
        DataScopeTypeEnum scope = userHospitalService.getDataScopeType(userId);
        if (scope == DataScopeTypeEnum.ALL) return new CardScope(true, null, List.of(), canClaim);
        if (productionRead || scope == DataScopeTypeEnum.CENTER) {
            return new CardScope(false, user.getCenterId(), List.of(), canClaim);
        }
        var orders = new LambdaQueryWrapper<OrderMainEntity>().select(OrderMainEntity::getId)
                .eq(orderId != null, OrderMainEntity::getId, orderId);
        orderQueryHelper.buildDataScopeCondition(orders, userId, scope);
        List<Long> orderIds = orderMainMapper.selectList(orders).stream().map(OrderMainEntity::getId).toList();
        return new CardScope(false, null, orderIds, false);
    }

    private static boolean isClaimRole(UserEntity user) {
        return user.getRoleCode() != null && DEVICE_OPERATION_ROLES.contains(user.getRoleCode());
    }

    private record CardScope(boolean allAssigned, Long centerId, List<Long> orderIds, boolean canClaim) {
        boolean includes(ProductionRecordEntity card) {
            if (card.getProcessingCenterId() == null) {
                return canClaim && FlowStatusEnum.DESIGN_COMPLETED.getValue().equals(card.getStatus());
            }
            return allAssigned || Objects.equals(centerId, card.getProcessingCenterId())
                    || (card.getOrderId() != null && orderIds.contains(card.getOrderId()));
        }

        void applyTo(LambdaQueryWrapper<ProductionRecordEntity> query) {
            query.and(visible -> {
                if (allAssigned) {
                    visible.isNotNull(ProductionRecordEntity::getProcessingCenterId);
                } else if (centerId != null) {
                    visible.eq(ProductionRecordEntity::getProcessingCenterId, centerId);
                } else if (!orderIds.isEmpty()) {
                    visible.isNotNull(ProductionRecordEntity::getProcessingCenterId).in(ProductionRecordEntity::getOrderId, orderIds);
                } else {
                    visible.apply("1=0");
                }
                if (canClaim) {
                    visible.or(card -> card.isNull(ProductionRecordEntity::getProcessingCenterId)
                            .eq(ProductionRecordEntity::getStatus, FlowStatusEnum.DESIGN_COMPLETED.getValue()));
                }
            });
        }
    }

    @Override
    public void resetColumnConfig() {
        userService.update(new LambdaUpdateWrapper<UserEntity>()
                .eq(UserEntity::getId, StpUtil.getLoginIdAsLong())
                .set(UserEntity::getProductionColumnSettings, null));
    }

    /**
     * 导出生产产品台账Excel
     * <p>
     * 核心流程：
     * 1. 应用数据权限过滤（医院/加工中心/全部）
     * 2. 参数校验（至少一个查询条件）
     * 3. 查询总数（判断是否为空、是否超1万条）
     * 4. 查询数据（最多1万条）
     * 5. 生成Excel（超1万条时顶部红色警告）
     * </p>
     */
    @Override
    public byte[] exportProductLedger(ProductLedgerExportDTO dto) {
        ProductLedgerExportDTO queryDto = BeanUtil.copyProperties(dto, ProductLedgerExportDTO.class);

        // 应用数据权限：根据用户角色自动注入 hospitalIds 或 centerIds
        applyDataScopeForExport(queryDto);

        // 日期范围按闭区间处理，Mapper 会将结束日期扩展到次日零点之前
        if (queryDto.getEndTime() != null) {
            if (queryDto.getStartTime() != null && queryDto.getStartTime().isAfter(queryDto.getEndTime())) {
                throw new BusinessException(ErrorCodeEnum.PARAM_ERROR.getCode(), "开始时间不能晚于结束时间");
            }
        }

        // 查询总数
        Long totalCount = productMapper.countProductLedgerData(queryDto);
        if (totalCount == 0) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND.getCode(), "未查询到符合条件的数据");
        }

        // 最多导出一万件成品，每个关联模型占一行。
        List<Map<String, Object>> dataList = productMapper.listProductLedgerData(queryDto);

        if (dataList.stream().anyMatch(row -> StrUtil.isBlank((String) row.get("order_code")))) {
            throw new BusinessException("生产产品台账缺少订单展示编号");
        }
        log.info("导出生产产品台账: 成品总数={}, 导出明细行数={}, dto={}", totalCount, dataList.size(), queryDto);

        // 生成Excel
        try {
            return productLedgerExcelBuilder.build(dataList, totalCount);
        } catch (Exception e) {
            log.error("导出生产产品台账失败: dto={}", queryDto, e);
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR.getCode(), "Excel生成失败：" + e.getMessage());
        }
    }

    /**
     * 应用数据权限过滤（仅用于导出功能）
     * <p>
     * 权限策略：
     * - 医院角色：只能导出本医院订单的生产数据，通过 dto.hospitalIds 过滤
     * - 加工中心角色：只能导出分配给自己中心的数据，通过 dto.centerIds 过滤
     * - 全部权限：可导出全部数据，不添加过滤条件
     * - 其他角色：拒绝导出
     * </p>
     *
     * @param dto 查询条件DTO，方法内会自动填充 hospitalIds 或 centerIds
     * @throws BusinessException 无权限或未绑定医院/加工中心时抛出
     */
    private void applyDataScopeForExport(ProductLedgerExportDTO dto) {
        Long userId = StpUtil.getLoginIdAsLong();
        DataScopeTypeEnum scopeType = userHospitalService.getDataScopeType(userId);

        switch (scopeType) {
            case HOSPITALS:
                // 医院权限：获取用户绑定的所有医院ID
                List<Long> hospitalIds = userHospitalService.getHospitalIdsByUserId(userId);
                if (hospitalIds.isEmpty()) {
                    throw new BusinessException(ErrorCodeEnum.PARAM_ERROR.getCode(), "您未绑定任何医院，无权导出数据");
                }
                dto.setHospitalIds(hospitalIds);
                log.info("医院数据权限: userId={}, hospitalIds={}", userId, hospitalIds);
                break;

            case CENTER:
                // 加工中心权限：获取用户绑定的加工中心ID
                UserEntity currentUser = userMapper.selectById(userId);
                if (currentUser == null || currentUser.getCenterId() == null) {
                    throw new BusinessException(ErrorCodeEnum.PARAM_ERROR.getCode(), "您未绑定加工中心，无权导出数据");
                }
                dto.setCenterIds(List.of(currentUser.getCenterId()));
                log.info("加工中心数据权限: userId={}, centerId={}", userId, currentUser.getCenterId());
                break;

            case ALL:
                // 全部权限：不添加过滤条件
                log.info("全部数据权限: userId={}", userId);
                break;

            default:
                log.warn("不支持的数据权限类型: userId={}, scopeType={}", userId, scopeType);
                throw new BusinessException(ErrorCodeEnum.PARAM_ERROR.getCode(), "您没有导出权限");
        }
    }
}
