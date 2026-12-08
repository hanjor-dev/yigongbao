package com.yigongbao.module.design.service.impl;

import com.yigongbao.module.design.service.ProcessingApplicationService;
import com.yigongbao.module.design.mapper.ProcessingApplicationMapper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.design.helper.PackageProductionQualifications;
import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.common.constant.StatusConstants;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.constant.PhysicalDeliveryConstants;
import com.yigongbao.common.enums.DataScopeTypeEnum;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.FileBizTypeEnum;
import com.yigongbao.common.enums.OrderTypeEnum;
import com.yigongbao.common.enums.SystemConfigKeyEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.flow.enums.FlowActionEnum;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.flow.service.FlowStatusColorResolver;
import com.yigongbao.flow.facade.FlowFacade;
import com.yigongbao.flow.operator.FlowOperator;
import com.yigongbao.flow.result.TransitionResult;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.module.design.dto.DesignWorkorderQueryDTO;
import com.yigongbao.module.design.dto.DesignWorkorderStatisticsQueryDTO;
import com.yigongbao.module.design.dto.SaveDesignColumnConfigDTO;
import com.yigongbao.module.design.entity.DesignDrawingEntity;
import com.yigongbao.module.design.entity.DesignInstructionEntity;
import com.yigongbao.module.design.entity.DesignModelEntity;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.entity.DesignProductEntity;
import com.yigongbao.module.design.entity.DesignReviewEntity;
import com.yigongbao.module.design.helper.DesignQueryHelper;
import com.yigongbao.module.design.mapper.DesignDrawingMapper;
import com.yigongbao.module.design.mapper.DesignInstructionMapper;
import com.yigongbao.module.design.mapper.DesignModelMapper;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.design.mapper.DesignProductMapper;
import com.yigongbao.module.design.mapper.DesignReviewMapper;
import com.yigongbao.module.design.mapper.DesignWorkorderStatisticsMapper;
import com.yigongbao.module.design.service.DesignDocService;
import com.yigongbao.module.design.service.DesignFileService;
import com.yigongbao.module.design.service.DesignWorkorderService;
import com.yigongbao.module.design.vo.DesignColumnConfigVO;
import com.yigongbao.module.design.vo.DesignDocVersionVO;
import com.yigongbao.module.design.vo.DesignModelVO;
import com.yigongbao.module.design.vo.DesignPackageVO;
import com.yigongbao.module.design.vo.DesignWorkorderDetailVO;
import com.yigongbao.module.design.vo.DesignWorkorderListVO;
import com.yigongbao.module.design.vo.DesignWorkorderStatisticsVO;
import com.yigongbao.module.design.vo.SubmitCheckVO;
import com.yigongbao.module.order.entity.OrderFileEntity;
import com.yigongbao.module.order.entity.OrderItemEntity;
import com.yigongbao.module.order.mapper.OrderFileMapper;
import com.yigongbao.module.order.service.OrderCancelApplyService;
import com.yigongbao.module.order.service.OrderItemService;
import com.yigongbao.module.order.service.OrderMainService;
import com.yigongbao.module.order.vo.order.OrderDetailVO;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.service.UserHospitalService;
import com.yigongbao.module.system.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 设计工单查询服务实现类
 *
 * @author hanjor
 * @date 2026-04-16
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DesignWorkorderServiceImpl implements DesignWorkorderService {

    private final OrderMainService orderMainService;
    private final OrderItemService orderItemService;
    private final OrderMainMapper orderMainMapper;
    private final ProcessingApplicationService processingApplications;
    private final ProcessingApplicationMapper processingApplicationMapper;
    private final PackageProductionQualifications qualifications;
    private final FileService fileService;
    private final DesignPackageMapper designPackageMapper;
    private final DesignProductMapper designProductMapper;
    private final DesignInstructionMapper designInstructionMapper;
    private final DesignDrawingMapper designDrawingMapper;
    private final DesignModelMapper designModelMapper;
    private final DesignReviewMapper designReviewMapper;
    private final DesignWorkorderStatisticsMapper designWorkorderStatisticsMapper;
    private final UserService userService;
    private final UserHospitalService userHospitalService;
    private final DesignQueryHelper designQueryHelper;
    private final ConfigService configService;
    private final ObjectMapper objectMapper;
    private final FlowFacade flowFacade;
    private final DesignFileService designFileService;
    private final DesignDocService designDocService;
    private final OrderFileMapper orderFileMapper;
    private final com.yigongbao.module.order.mapper.OrderDesignerAssignmentLogMapper assignmentLogMapper;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;
    private final com.yigongbao.module.order.service.OrderCancelApplyService cancelApplyService;
    private final FlowStatusColorResolver flowStatusColorResolver;
    private final com.yigongbao.module.design.service.DesignPackageBatchService packageBatchService;

    @Override
    public DesignWorkorderStatisticsVO getStatistics(DesignWorkorderStatisticsQueryDTO dto) {
        Long currentUserId = designQueryHelper.getCurrentUserId();
        UserEntity currentUser = designQueryHelper.getCurrentUser();
        DataScopeTypeEnum scopeType = userHospitalService.getDataScopeType(currentUserId);
        LambdaQueryWrapper<OrderMainEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(OrderMainEntity::getIsDeleted, StatusConstants.NOT_DELETED)
                .ge(OrderMainEntity::getStatus, FlowStatusEnum.PENDING_DESIGN.getValue())
                .lt(OrderMainEntity::getStatus, FlowStatusEnum.CANCELLED.getValue());
        designQueryHelper.buildDataScopeCondition(wrapper, currentUser, scopeType);
        if (StrUtil.isNotBlank(dto.getOrderCode())) {
            wrapper.and(w -> w.like(OrderMainEntity::getPublicOrderCode, dto.getOrderCode())
                    .or().like(OrderMainEntity::getOrgName, dto.getOrderCode())
                    .or().like(OrderMainEntity::getOperatorName, dto.getOrderCode())
                    .or().like(OrderMainEntity::getHospitalName, dto.getOrderCode())
                    .or().like(OrderMainEntity::getPatientName, dto.getOrderCode()));
        }
        wrapper.eq(dto.getIsUrgent() != null, OrderMainEntity::getIsUrgent, dto.getIsUrgent())
                .eq(dto.getHospitalId() != null, OrderMainEntity::getHospitalId, dto.getHospitalId())
                .eq(StrUtil.isNotBlank(dto.getBusinessType()), OrderMainEntity::getBusinessType, dto.getBusinessType())
                .ge(dto.getCreateTimeStart() != null, OrderMainEntity::getCreateTime, dto.getCreateTimeStart())
                .lt(dto.getCreateTimeEnd() != null, OrderMainEntity::getCreateTime,
                        toExclusiveEndTime(dto.getCreateTimeEnd()));
        DesignWorkorderStatisticsVO result = designWorkorderStatisticsMapper.selectStatistics(wrapper);
        return result == null ? new DesignWorkorderStatisticsVO() : result;
    }

    /**
     * 分页查询设计工单列表
     * 按当前用户的数据权限范围过滤，固定查询设计阶段（phase=20）的工单
     *
     * @param queryDTO 查询参数
     * @return 分页工单列表
     */
    @Override
    public IPage<DesignWorkorderListVO> listWorkorders(DesignWorkorderQueryDTO queryDTO) {
        // 获取当前用户信息和数据权限类型
        Long currentUserId = designQueryHelper.getCurrentUserId();
        UserEntity currentUser = designQueryHelper.getCurrentUser();
        DataScopeTypeEnum scopeType = userHospitalService.getDataScopeType(currentUserId);

        // 构建查询条件
        LambdaQueryWrapper<OrderMainEntity> wrapper = new LambdaQueryWrapper<>();

        // 注入数据权限过滤（按 designer_id）
        designQueryHelper.buildDataScopeCondition(wrapper, currentUser, scopeType);

        // 动态筛选条件
        // orderCode 参数：多字段模糊搜索（订单编号/机构名称/业务员姓名/医院名称/患者名字）
        if (StrUtil.isNotBlank(queryDTO.getOrderCode())) {
            wrapper.and(w -> w.like(OrderMainEntity::getPublicOrderCode, queryDTO.getOrderCode())
                    .or().like(OrderMainEntity::getOrgName, queryDTO.getOrderCode())
                    .or().like(OrderMainEntity::getOperatorName, queryDTO.getOrderCode())
                    .or().like(OrderMainEntity::getHospitalName, queryDTO.getOrderCode())
                    .or().like(OrderMainEntity::getPatientName, queryDTO.getOrderCode()));
        }
        // 状态筛选
        if (queryDTO.getStatus() != null) {
            // 传入状态时始终精确匹配，不将设计完成扩展为后续状态。
            wrapper.eq(OrderMainEntity::getStatus, queryDTO.getStatus());
        } else {
            // 未传状态：查询从待设计到后续所有状态（排除已取消）
            wrapper.ge(OrderMainEntity::getStatus, FlowStatusEnum.PENDING_DESIGN.getValue())
                   .lt(OrderMainEntity::getStatus, FlowStatusEnum.CANCELLED.getValue());
        }
        wrapper.eq(queryDTO.getIsUrgent() != null, OrderMainEntity::getIsUrgent, queryDTO.getIsUrgent());
        wrapper.eq(queryDTO.getHospitalId() != null, OrderMainEntity::getHospitalId, queryDTO.getHospitalId());
        wrapper.eq(StrUtil.isNotBlank(queryDTO.getBusinessType()), OrderMainEntity::getBusinessType, queryDTO.getBusinessType());
        wrapper.ge(queryDTO.getCreateTimeStart() != null, OrderMainEntity::getCreateTime, queryDTO.getCreateTimeStart());
        wrapper.lt(queryDTO.getCreateTimeEnd() != null, OrderMainEntity::getCreateTime, toExclusiveEndTime(queryDTO.getCreateTimeEnd()));

        // 排序
        designQueryHelper.applySort(wrapper, queryDTO.getSortField(), queryDTO.getSortOrder());

        // 分页参数校验（pageSize 最大 100）
        int pageSize = queryDTO.getPageSize() == null ? 10 : Math.min(queryDTO.getPageSize(), 100);
        int pageNum = queryDTO.getPageNum() == null ? 1 : queryDTO.getPageNum();
        IPage<OrderMainEntity> entityPage = orderMainService.page(new Page<>(pageNum, pageSize), wrapper);

        // 转换为列表 VO
        List<OrderMainEntity> entities = entityPage.getRecords();
        List<DesignWorkorderListVO> voList = entities.stream()
                .map(this::toWorkorderListVO)
                .collect(Collectors.toList());

        // 批量填充重建项目摘要（避免 N+1 问题）
        fillRebuildProjectSummary(voList);

        fillPackageProgress(voList, entities);

        // 批量填充驳回原因
        fillRejectReason(voList);

        // 批量填充修改页面访问权限

        // 构建返回分页对象
        IPage<DesignWorkorderListVO> resultPage = new Page<>(entityPage.getCurrent(), entityPage.getSize(), entityPage.getTotal());
        resultPage.setRecords(voList);
        return resultPage;
    }

    private LocalDateTime toExclusiveEndTime(LocalDateTime endTime) {
        return endTime == null ? null : endTime.toLocalDate().plusDays(1).atStartOfDay();
    }

    /**
     * 获取工单详情
     *
     * @param orderId 订单ID
     * @return 工单详情 VO
     */
    @Override
    public DesignWorkorderDetailVO getWorkorderDetail(Long orderId) {
        OrderMainEntity order = orderMainService.getById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND);
        }

        DesignWorkorderDetailVO vo = new DesignWorkorderDetailVO();

        // 基本信息
        vo.setId(order.getId());
        vo.setOrderCode(order.getPublicOrderCode());
        vo.setPublicOrderCode(order.getPublicOrderCode());
        vo.setProvideUdi(order.getProvideUdi());
        vo.setStatus(order.getStatus());
        vo.setStatusName(designQueryHelper.getStatusName(order.getStatus()));
        vo.setStatusColor(flowStatusColorResolver.getColor(order.getStatus()));
        vo.setPhase(order.getPhase());
        vo.setPhaseName(designQueryHelper.getPhaseName(order.getPhase()));
        vo.setDesignerRemark(order.getDesignerRemark());

        // 订单类型
        vo.setOrderType(order.getOrderType());
        vo.setOrderTypeName(designQueryHelper.getOrderTypeName(order.getOrderType()));
        vo.setNeedsPhysicalDelivery(order.getNeedsPhysicalDelivery());
        vo.setNeedsPhysicalDeliveryName(designQueryHelper.getNeedsPhysicalDeliveryName(order.getNeedsPhysicalDelivery()));
        vo.setBusinessType(order.getBusinessType());
        vo.setBusinessTypeName(designQueryHelper.getDictName(order.getBusinessType()));

        // 机构信息
        vo.setOrgId(order.getOrgId());
        vo.setOrgName(order.getOrgName());
        vo.setOperatorId(order.getOperatorId());
        vo.setOperatorName(order.getOperatorName());
        vo.setOperatorPhone(order.getOperatorPhone());

        // 医院信息
        vo.setHospitalId(order.getHospitalId());
        vo.setHospitalName(order.getHospitalName());
        vo.setHospitalDeptName(order.getHospitalDeptName());
        vo.setAreaName(order.getAreaName());
        vo.setFullAreaName(order.getFullAreaName());

        // 医生/患者信息
        vo.setDoctorName(order.getDoctorName());
        vo.setDoctorPhone(order.getDoctorPhone());
        vo.setPatientName(order.getPatientName());
        vo.setPatientAge(order.getPatientAge());
        vo.setPatientGender(order.getPatientGender());
        vo.setPatientGenderName(designQueryHelper.getGenderName(order.getPatientGender()));

        // 业务信息
        vo.setIsUrgent(order.getIsUrgent());
        vo.setIsPostal(order.getIsPostal());
        vo.setPostalAddress(order.getPostalAddress());
        vo.setExpectedDeliveryDate(order.getExpectedDeliveryDate());

        // 设计信息
        vo.setDesignerId(order.getDesignerId());
        vo.setDesignerName(order.getDesignerName());
        vo.setDesignStartTime(order.getDesignStartTime());
        vo.setDesignSubmitTime(order.getDesignSubmitTime());
        vo.setVersion(order.getVersion());

        // 最近一次驳回原因
        vo.setRejectReason(getLatestRejectReason(orderId));

        // 重建项目列表
        var items = orderItemService.listByOrderId(orderId);
        vo.setRebuildProjectList(buildRebuildProjectList(items));

        // 提交校验状态（读取系统配置的设计模式）
        Integer designMode = getDesignMode();
        vo.setDesignMode(designMode);
        fillOrderImageFiles(vo, order);
        fillDesignFiles(vo, orderId);
        vo.setMedicalPackageAllowed(qualifications.medicalOrderIds(List.of(order)).contains(orderId));
        vo.setProductionTypes(vo.getPackageList().stream()
                .filter(pkg -> !pkg.isPrintCancellationHistory())
                .filter(pkg -> pkg.getBatchId() == null || (pkg.getBatchStatus() != null && !"CANCELLED".equals(pkg.getBatchStatus())))
                .map(DesignPackageVO::getProductionType).filter(Objects::nonNull).distinct().sorted().toList());
        vo.setSubmitCheck(buildSubmitCheck(order, vo.getPackageList(), items));
        return vo;
    }

    /** 保存设计师备注。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveDesignerRemark(Long orderId, String remark) {
        OrderMainEntity order = orderMainService.getById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }

        Long currentUserId = StpUtil.getLoginIdAsLong();
        if (!currentUserId.equals(order.getDesignerId())) {
            log.warn("非分配设计师，无权保存设计师备注: orderId={}, designerId={}, currentUserId={}",
                    orderId, order.getDesignerId(), currentUserId);
            throw new BusinessException(ErrorCodeEnum.ORDER_DESIGNER_MISMATCH);
        }

        OrderMainEntity update = new OrderMainEntity();
        update.setId(orderId);
        update.setDesignerRemark(remark);
        if (!orderMainService.updateById(update)) {
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR, "设计师备注保存失败");
        }
    }

    /**
     * 获取当前用户列配置
     *
     * @return 列配置 VO
     */
    @Override
    public DesignColumnConfigVO getColumnConfig() {
        return designQueryHelper.getColumnConfig();
    }

    /**
     * 保存用户列配置到 sys_user.design_column_settings
     *
     * @param dto 列配置参数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveColumnConfig(SaveDesignColumnConfigDTO dto) {
        Long currentUserId = designQueryHelper.getCurrentUserId();
        UserEntity user = userService.getById(currentUserId);
        if (user == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND);
        }

        // 将列配置序列化为 JSON 写入 design_column_settings 字段
        DesignColumnConfigVO configVO = new DesignColumnConfigVO();
        configVO.extensions().putAll(dto.extensions());
        if (dto.getColumns() != null) {
            List<DesignColumnConfigVO.ColumnItemVO> columnItems = dto.getColumns().stream()
                    .map(item -> {
                        DesignColumnConfigVO.ColumnItemVO colVO = new DesignColumnConfigVO.ColumnItemVO();
                        colVO.extensions().putAll(item.extensions());
                        colVO.setField(item.getField());
                        colVO.setLabel(item.getLabel());
                        colVO.setVisible(item.getVisible());
                        colVO.setSort(item.getSort());
                        colVO.setWidth(item.getWidth());
                        colVO.setFixed(item.getFixed());
                        return colVO;
                    })
                    .collect(Collectors.toList());
            configVO.setColumns(columnItems);
        }
        configVO.retainExtensions(user.getDesignColumnSettings(),
                source -> objectMapper.readValue(source, DesignColumnConfigVO.class));
        configVO = designQueryHelper.mergeWithDefault(configVO, designQueryHelper.getSystemDefaultColumnConfig());
        configVO.setVersion(com.yigongbao.common.constant.ColumnConfigConstants.CURRENT_VERSION);

        try {
            String configJson = objectMapper.writeValueAsString(configVO);
            UserEntity update = new UserEntity();
            update.setId(currentUserId);
            update.setDesignColumnSettings(configJson);
            userService.updateById(update);
            log.info("保存用户设计列配置: userId={}", currentUserId);
        } catch (JsonProcessingException e) {
            log.error("序列化列配置失败: userId={}", currentUserId, e);
            throw new BusinessException(ErrorCodeEnum.SERVER_ERROR, "列配置保存失败");
        }
    }

    @Override
    public void resetColumnConfig() {
        userService.update(new LambdaUpdateWrapper<UserEntity>()
                .eq(UserEntity::getId, StpUtil.getLoginIdAsLong())
                .set(UserEntity::getDesignColumnSettings, null));
    }

    /**
     * 设计师开始设计
     * <p>
     * 校验规则：订单必须处于 PENDING_DESIGN 状态，且当前登录用户是该订单的分配设计师。
     * 执行后更新：phase、status、designStartTime、currentHandlerId、currentHandlerName。
     * </p>
     *
     * @param orderId 订单ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void startDesign(Long orderId, Integer version) {
        // 1. 校验订单存在
        OrderMainEntity order = orderMainService.getById(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }

        // 检查是否存在待审核的取消申请
        if (cancelApplyService.hasPendingCancelApply(orderId)) {
            log.warn("订单存在待审核的取消申请，不允许开始设计: orderId={}", orderId);
            throw new BusinessException(ErrorCodeEnum.ORDER_CANCEL_APPLY_PENDING);
        }

        // 2. 校验订单状态（必须是待设计）
        if (!FlowStatusEnum.PENDING_DESIGN.getValue().equals(order.getStatus())) {
            log.warn("订单状态不允许开始设计，orderId={}, status={}", orderId, order.getStatus());
            throw new BusinessException(ErrorCodeEnum.ORDER_STATUS_ERROR);
        }

        // 3. 校验当前登录用户是该订单的分配设计师
        Long currentUserId = StpUtil.getLoginIdAsLong();
        if (!currentUserId.equals(order.getDesignerId())) {
            log.warn("非分配设计师，无权开始设计，orderId={}, designerId={}, currentUserId={}",
                    orderId, order.getDesignerId(), currentUserId);
            throw new BusinessException(ErrorCodeEnum.ORDER_DESIGNER_MISMATCH);
        }

        // 4. 查询当前用户姓名（用于冗余字段回写）
        UserEntity currentUser = userService.getById(currentUserId);
        String currentUserName = currentUser != null ? currentUser.getRealName() : null;

        // 5. 通过 FlowFacade 执行状态流转（PENDING_DESIGN → DESIGN_IN_PROGRESS）
        try {
            TransitionResult result = flowFacade.executeFlow(orderId, FlowActionEnum.START_DESIGN,
                    FlowOperator.of(currentUserId, currentUserName), version);

            // 6. 使用乐观锁更新订单状态和设计开始时间
            boolean updated = orderMainService.update(new LambdaUpdateWrapper<OrderMainEntity>()
                    .eq(OrderMainEntity::getId, orderId)
                    .eq(OrderMainEntity::getVersion, version)
                    .set(OrderMainEntity::getPhase, result.getTargetPhase())
                    .set(OrderMainEntity::getStatus, result.getFinalStatus())
                    .set(OrderMainEntity::getDesignStartTime, LocalDateTime.now())
                    .set(OrderMainEntity::getCurrentHandlerId, currentUserId)
                    .set(OrderMainEntity::getCurrentHandlerName, currentUserName));

            if (!updated) {
                throw new BusinessException(ErrorCodeEnum.ORDER_VERSION_CONFLICT);
            }

            log.info("设计师开始设计: orderId={}, {} -> {}, designerId={}",
                orderId, FlowStatusEnum.PENDING_DESIGN.getName(), FlowStatusEnum.DESIGN_IN_PROGRESS.getName(), currentUserId);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("开始设计异常: orderId={}", orderId, e);
            throw e;
        }
    }

    // ==================== 私有辅助方法 ====================

    /**
     * 填充订单影像文件（影像数据 10.1 和影像报告 10.2）
     * 从 order_file 表查询关联记录，再通过 fileService 批量获取文件详情
     *
     * @param vo      工单详情 VO
     * @param orderId 订单ID
     */
    private void fillOrderImageFiles(DesignWorkorderDetailVO vo, OrderMainEntity order) {
        Long orderId = order.getId();
        List<OrderFileEntity> orderFiles = orderFileMapper.selectList(
                new LambdaQueryWrapper<OrderFileEntity>()
                        .eq(OrderFileEntity::getOrderId, orderId)
                        .eq(OrderFileEntity::getIsDeleted, StatusConstants.NOT_DELETED)
                        .orderByAsc(OrderFileEntity::getId));
        if (orderFiles.isEmpty()) {
            vo.setImageDataFiles(Collections.emptyList());
            vo.setImageReportFiles(Collections.emptyList());
            return;
        }
        // 批量查询文件详情，避免 N+1
        List<String> fileIds = orderFiles.stream().map(OrderFileEntity::getFileId).collect(Collectors.toList());
        List<FileVO> fileVOs = fileService.listByIds(fileIds);
        Map<String, FileVO> fileVOMap = fileVOs.stream()
                .collect(Collectors.toMap(FileVO::getId, f -> f, (v1, v2) -> v1));

        List<OrderDetailVO.OrderFileVO> imageDataFiles = new ArrayList<>();
        List<OrderDetailVO.OrderFileVO> imageReportFiles = new ArrayList<>();
        for (OrderFileEntity orderFile : orderFiles) {
            FileVO fileVO = fileVOMap.get(orderFile.getFileId());
            if (fileVO == null) {
                continue;
            }
            OrderDetailVO.OrderFileVO item = toOrderFileVO(orderFile, com.yigongbao.module.design.helper.DesignDisplayFiles.project(fileService, order, fileVO));
            if (FileBizTypeEnum.IMAGE_DATA.getDictCode().equals(orderFile.getFileCategory())) {
                imageDataFiles.add(item);
            } else if (FileBizTypeEnum.IMAGE_REPORT.getDictCode().equals(orderFile.getFileCategory())) {
                imageReportFiles.add(item);
            }
        }
        vo.setImageDataFiles(imageDataFiles);
        vo.setImageReportFiles(imageReportFiles);
    }

    /**
     * 填充设计阶段文件：数据包列表（含包内文件 + 最新版指令单/图纸）、可视化模型、设计报告
     *
     * @param vo      工单详情 VO
     * @param orderId 订单ID
     */
    private void fillDesignFiles(DesignWorkorderDetailVO vo, Long orderId) {
        // 数据包列表（含包内文件）
        List<DesignPackageVO> packages = designFileService.listPackages(orderId);

        var currentPackages = packages.stream().filter(pkg -> !pkg.isPrintCancellationHistory()).toList();
        if (!currentPackages.isEmpty()) {
            // 历史包已从归档文书填充，其他包按当前产品分类补全
            Set<Long> packageIds = currentPackages.stream().map(DesignPackageVO::getId).collect(Collectors.toSet());
            Map<Long, DesignDocVersionVO> latestInstructions = designDocService.getLatestInstructionMap(packageIds);
            Map<Long, List<DesignDocVersionVO>> latestDrawings = designDocService.getLatestDrawingGroups(packageIds);
            List<DesignProductEntity> products = designProductMapper.selectList(
                    new LambdaQueryWrapper<DesignProductEntity>()
                            .in(DesignProductEntity::getPackageId, packageIds));
            Map<Long, Set<String>> productCategories = products.stream()
                    .filter(product -> product.getProductCategory() != null
                            && !product.getProductCategory().isBlank())
                    .collect(Collectors.groupingBy(DesignProductEntity::getPackageId,
                            Collectors.mapping(DesignProductEntity::getProductCategory, Collectors.toSet())));
            for (DesignPackageVO pkg : currentPackages) {
                pkg.setLatestInstruction(latestInstructions.get(pkg.getId()));
                List<DesignDocVersionVO> drawings = latestDrawings.getOrDefault(pkg.getId(), Collections.emptyList());
                pkg.setLatestDrawings(drawings);
                int categoryCount = productCategories.getOrDefault(pkg.getId(), Collections.emptySet()).size();
                if (categoryCount <= 1 && drawings.size() == 1) {
                    pkg.setLatestDrawing(drawings.get(0));
                } else {
                    pkg.setLatestDrawing(null);
                }
            }
        }
        vo.setPackageList(packages);

        // 可视化模型列表
        vo.setModelList(designFileService.listModels(orderId));

        // 设计报告
        vo.setReports(designFileService.getReports(orderId));
    }

    /**
     * OrderFileEntity + FileVO 转 OrderDetailVO.OrderFileVO
     */
    private OrderDetailVO.OrderFileVO toOrderFileVO(OrderFileEntity orderFile, FileVO fileVO) {
        OrderDetailVO.OrderFileVO item = new OrderDetailVO.OrderFileVO();
        item.setFileId(orderFile.getFileId());
        item.setFileName(fileVO.getFileName());
        item.setFileCategory(orderFile.getFileCategory());
        FileBizTypeEnum biz = FileBizTypeEnum.getByDictCode(orderFile.getFileCategory());
        item.setFileCategoryName(biz != null ? biz.getName() : null);
        item.setFileUrl(fileVO.getFileUrl());
        item.setDownloadUrl(fileVO.getDownloadUrl());
        item.setThUrl(fileVO.getThUrl());
        item.setFileSize(fileVO.getFileSize());
        item.setFileSizeText(fileVO.getFileSizeText());
        item.setFileExt(fileVO.getFileExt());
        return item;
    }

    /**
     * 将订单主表实体转换为工单列表 VO（不含批量填充字段）
     */
    private DesignWorkorderListVO toWorkorderListVO(OrderMainEntity entity) {
        DesignWorkorderListVO vo = new DesignWorkorderListVO();
        vo.setId(entity.getId());
        vo.setIsUrgent(entity.getIsUrgent());
        vo.setOrderCode(entity.getPublicOrderCode());
        vo.setPublicOrderCode(entity.getPublicOrderCode());
        vo.setProvideUdi(entity.getProvideUdi());
        vo.setStatus(entity.getStatus());
        vo.setStatusName(designQueryHelper.getStatusName(entity.getStatus()));
        vo.setStatusColor(flowStatusColorResolver.getColor(entity.getStatus()));
        vo.setBusinessType(entity.getBusinessType());
        vo.setBusinessTypeName(designQueryHelper.getDictName(entity.getBusinessType()));
        vo.setOrderType(entity.getOrderType());
        vo.setOrderTypeName(designQueryHelper.getOrderTypeName(entity.getOrderType()));
        vo.setNeedsPhysicalDelivery(entity.getNeedsPhysicalDelivery());
        vo.setNeedsPhysicalDeliveryName(designQueryHelper.getNeedsPhysicalDeliveryName(entity.getNeedsPhysicalDelivery()));
        vo.setPatientName(entity.getPatientName());
        vo.setHospitalId(entity.getHospitalId());
        vo.setHospitalName(entity.getHospitalName());
        vo.setHospitalDeptName(entity.getHospitalDeptName());
        vo.setDoctorName(entity.getDoctorName());
        vo.setAreaName(entity.getAreaName());
        vo.setDesignerId(entity.getDesignerId());
        vo.setDesignerName(entity.getDesignerName());
        vo.setDesignerRemark(entity.getDesignerRemark());
        vo.setDesignStartTime(entity.getDesignStartTime());
        vo.setDesignSubmitTime(entity.getDesignSubmitTime());
        vo.setExpectedDeliveryDate(entity.getExpectedDeliveryDate());
        vo.setCreateTime(entity.getCreateTime());
        return vo;
    }

    /**
     * 批量填充工单列表的重建项目摘要（避免 N+1 查询）
     * 格式：左髋骨导板, 右髋骨模型
     */
    private void fillRebuildProjectSummary(List<DesignWorkorderListVO> voList) {
        if (voList.isEmpty()) {
            return;
        }
        List<Long> orderIds = voList.stream().map(DesignWorkorderListVO::getId).collect(Collectors.toList());
        List<OrderItemEntity> allItems = orderItemService.listByOrderIds(orderIds);
        Map<Long, List<OrderItemEntity>> itemsByOrderId = allItems.stream()
                .collect(Collectors.groupingBy(OrderItemEntity::getOrderId));

        for (DesignWorkorderListVO vo : voList) {
            List<OrderItemEntity> items = itemsByOrderId.get(vo.getId());
            if (items != null && !items.isEmpty()) {
                String summary = items.stream()
                        .map(item -> {
                            String bodyPart = StrUtil.isNotBlank(item.getBodyPartName()) ? item.getBodyPartName() : "";
                            String project = StrUtil.isNotBlank(item.getProjectName()) ? item.getProjectName() : "";
                            return bodyPart + project;
                        })
                        .filter(StrUtil::isNotBlank)
                        .collect(Collectors.joining(", "));
                vo.setRebuildProjectSummary(summary);
            }
        }
    }

    /** 一页工单共享包清单，再按有效路线分别读取医疗打印信息和加工申请进度。 */
    private void fillPackageProgress(List<DesignWorkorderListVO> voList, List<OrderMainEntity> orders) {
        if (voList.isEmpty()) return;
        var ordersById = orders.stream().collect(Collectors.toMap(OrderMainEntity::getId, order -> order));
        var qualifiedIds = qualifications.medicalOrderIds(orders);
        var packages = designPackageMapper.selectList(DesignPackageMapper.activePackages()
                .select(DesignPackageEntity::getId, DesignPackageEntity::getOrderId)
                .in(DesignPackageEntity::getOrderId, ordersById.keySet()));
        var historical = qualifications.protectedPackages(orders);
        var types = qualifications.associatedTypes(packages.stream().filter(pkg -> historical.contains(pkg.getId())
                || PhysicalDeliveryConstants.needsProduction(ordersById.get(pkg.getOrderId()).getNeedsPhysicalDelivery())).toList(), historical);
        var byOrder = packages.stream().collect(Collectors.groupingBy(DesignPackageEntity::getOrderId));
        var routes = packages.stream().collect(Collectors.partitioningBy(
                pkg -> Integer.valueOf(2).equals(types.get(pkg.getId()))));
        var medicalIds = routes.get(false).stream().map(DesignPackageEntity::getId).toList();
        var processingIds = routes.get(true).stream().map(DesignPackageEntity::getId).toList();
        Set<Long> ordersWithPrintInfo = new HashSet<>();
        if (!medicalIds.isEmpty()) {
            designProductMapper.selectList(new LambdaQueryWrapper<DesignProductEntity>()
                            .select(DesignProductEntity::getOrderId).in(DesignProductEntity::getPackageId, medicalIds))
                    .forEach(product -> ordersWithPrintInfo.add(product.getOrderId()));
        }
        if (!processingIds.isEmpty()) {
            var historicalProcessingIds = processingIds.stream().filter(historical::contains).toList();
            ordersWithPrintInfo.addAll(processingApplicationMapper.ordersWithItemsForPackages(processingIds, historicalProcessingIds));
        }
        for (var vo : voList) {
            var order = ordersById.get(vo.getId());
            var orderPackages = byOrder.getOrDefault(vo.getId(), List.of());
            vo.setPackageCount(orderPackages.size());
            vo.setPrintCancellationHistoryTypes(orderPackages.stream().filter(pkg -> historical.contains(pkg.getId()))
                    .map(pkg -> types.get(pkg.getId())).filter(Objects::nonNull).distinct().sorted().toList());
            vo.setMedicalPackageAllowed(qualifiedIds.contains(vo.getId()));
            boolean physical = PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery());
            vo.setHasUnassignedPackage(physical && orderPackages.stream().anyMatch(pkg -> types.get(pkg.getId()) == null));
            vo.setProductionTypes(orderPackages.stream().filter(pkg -> physical).map(pkg -> types.get(pkg.getId()))
                    .filter(Objects::nonNull).distinct().sorted().toList());
            vo.setHasPrintInfo(ordersWithPrintInfo.contains(vo.getId()) ? StatusConstants.YES : StatusConstants.NO);
        }
    }

    /**
     * 批量填充工单列表的最近一次驳回原因（避免 N+1 查询）
     */
    private void fillRejectReason(List<DesignWorkorderListVO> voList) {
        if (voList.isEmpty()) {
            return;
        }
        List<Long> orderIds = voList.stream().map(DesignWorkorderListVO::getId).collect(Collectors.toList());
        // 查询所有相关驳回记录（reviewResult=0 为驳回），按创建时间倒序
        List<DesignReviewEntity> allReviews = designReviewMapper.selectList(
                new LambdaQueryWrapper<DesignReviewEntity>()
                        .in(DesignReviewEntity::getOrderId, orderIds)
                        .eq(DesignReviewEntity::getReviewResult, StatusConstants.NO)
                        .eq(DesignReviewEntity::getIsDeleted, StatusConstants.NOT_DELETED)
                        .orderByDesc(DesignReviewEntity::getCreateTime));
        // 按 orderId 取最近一条驳回记录（LinkedHashMap 保证插入有序，putIfAbsent 保证只取最新）
        Map<Long, String> rejectReasonByOrderId = new LinkedHashMap<>();
        for (DesignReviewEntity review : allReviews) {
            rejectReasonByOrderId.putIfAbsent(review.getOrderId(), review.getRejectReason());
        }
        for (DesignWorkorderListVO vo : voList) {
            vo.setRejectReason(rejectReasonByOrderId.get(vo.getId()));
        }
    }

    /**
     * 获取工单最近一次驳回原因
     */
    private String getLatestRejectReason(Long orderId) {
        List<DesignReviewEntity> reviews = designReviewMapper.selectList(
                new LambdaQueryWrapper<DesignReviewEntity>()
                        .eq(DesignReviewEntity::getOrderId, orderId)
                        .eq(DesignReviewEntity::getReviewResult, StatusConstants.NO)
                        .eq(DesignReviewEntity::getIsDeleted, StatusConstants.NOT_DELETED)
                        .orderByDesc(DesignReviewEntity::getCreateTime)
                        .last("LIMIT 1"));
        return reviews.isEmpty() ? null : reviews.get(0).getRejectReason();
    }

    /**
     * 构建详情页重建项目列表
     */
    private List<DesignWorkorderDetailVO.RebuildProjectItemVO> buildRebuildProjectList(List<OrderItemEntity> items) {
        return items.stream()
                .map(item -> {
                    DesignWorkorderDetailVO.RebuildProjectItemVO projectVO = new DesignWorkorderDetailVO.RebuildProjectItemVO();
                    projectVO.setProjectName(item.getProjectName());
                    projectVO.setBodyPartName(item.getBodyPartName());
                    projectVO.setCategoryCode(item.getCategoryCode());
                    projectVO.setCategoryName(item.getCategoryName());
                    projectVO.setCount(1);
                    projectVO.setProjectDesc(item.getProjectDesc());
                    projectVO.setFormingRequirement(item.getFormingRequirement());
                    projectVO.setOtherRequirement(item.getOtherRequirement());
                    return projectVO;
                })
                .collect(Collectors.toList());
    }

    /** 设计中只检查本次交接的包，交接后展示各包历史进度。 */
    private static String associationIssue(Integer type) {
        return type == null ? "请为每个数据包填写医疗打印信息或加工申请单" : "数据包业务关联冲突，请核对关联单据";
    }

    /** 实体交付订单含支辅具/夹板明细时可无包完成设计，已有生产包或追加批次时按正常交接处理。 */
    private boolean allowsFilelessBraceDesign(OrderMainEntity order, List<OrderItemEntity> items) {
        return Objects.equals(order.getNeedsPhysicalDelivery(), PhysicalDeliveryConstants.NEEDS_PHYSICAL_DELIVERY)
                && items.stream().anyMatch(item -> "支辅具/夹板".equals(item.getBodyPartName()))
                && packageBatchService.findUnfinished(order.getId()) == null
                && !designPackageMapper.exists(DesignPackageMapper.activePackages()
                        .eq(DesignPackageEntity::getOrderId, order.getId()));
    }

    private SubmitCheckVO buildSubmitCheck(OrderMainEntity order, List<DesignPackageVO> displayed,
                                          List<OrderItemEntity> items) {
        var check = new SubmitCheckVO();
        boolean physical = PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery());
        boolean designing = FlowStatusEnum.DESIGN_IN_PROGRESS.getValue().equals(order.getStatus());
        if (!physical) {
            check.setHasPackage(!displayed.isEmpty());
            check.setCanSubmit(designing);
            return check;
        }
        var byId = displayed.stream().collect(Collectors.toMap(DesignPackageVO::getId, pkg -> pkg));
        boolean submitted = order.getStatus() != null && order.getStatus() >= FlowStatusEnum.DESIGN_COMPLETED.getValue();
        Set<Long> medicalIds = new HashSet<>();
        List<Long> processingIds = new ArrayList<>();
        String associationIssue = null;
        if (submitted) {
            for (var pkg : displayed) {
                var type = pkg.getProductionType();
                if (type == null || type == 3) { associationIssue = associationIssue(type); continue; }
                if (OrderTypeEnum.NON_MEDICAL_DEVICE.getValue().equals(type)) processingIds.add(pkg.getId());
                else medicalIds.add(pkg.getId());
            }
        } else {
            var scope = designing ? handoffPackages(order.getId())
                    : designPackageMapper.selectList(new LambdaQueryWrapper<DesignPackageEntity>()
                            .eq(DesignPackageEntity::getOrderId, order.getId()).orderByAsc(DesignPackageEntity::getId));
            var types = qualifications.associatedTypes(scope);
            for (var pkg : scope) {
                var type = types.get(pkg.getId());
                if (type == null || type == 3) { associationIssue = associationIssue(type); continue; }
                if (type == 2) processingIds.add(pkg.getId());
                else medicalIds.add(pkg.getId());
            }
        }

        boolean hasPackages = associationIssue != null || !medicalIds.isEmpty() || !processingIds.isEmpty();
        check.setHasPackage(hasPackages);
        String issue = associationIssue;
        if (!hasPackages && !allowsFilelessBraceDesign(order, items)) {
            issue = "请先上传打印文件数据包";
        }
        if (!medicalIds.isEmpty()) {
            String medicalIssue = checkMedicalDocuments(medicalIds, check);
            if (issue == null) issue = medicalIssue;
            check.setHasModel(designModelMapper.selectCount(new LambdaQueryWrapper<DesignModelEntity>()
                    .eq(DesignModelEntity::getOrderId, order.getId())) > 0);
            check.setHasReport(!fileService.listByBiz(FileBizTypeEnum.DESIGN_REPORT.getDictCode(), order.getId()).isEmpty());
        }
        if (!processingIds.isEmpty()) {
            String processingIssue = null;
            for (var id : processingIds) {
                var progress = byId.get(id);
                if (progress == null) {
                    processingIssue = "打印包已发生变化，请刷新后重试";
                    break;
                }
                if (progress.getProcessingIssue() != null || !Boolean.TRUE.equals(progress.getPrintInfoCompleted())) {
                    processingIssue = Objects.requireNonNullElse(progress.getProcessingIssue(), "请检查本包的加工申请单");
                    break;
                }
            }
            check.setHasProcessingApplication(!processingIds.isEmpty() && processingIssue == null);
            if (issue == null) issue = processingIssue;
        }
        check.setCanSubmit(issue == null && designing);
        check.setBlockReason(issue);
        return check;
    }

    /**
     * 从系统配置中读取当前设计模式，供前端展示 viewer 入口等 UI 决策使用
     * 后端提交校验不依赖此值，返回 null 时前端降级为离线 UI
     */
    private Integer getDesignMode() {
        try {
            String modeStr = configService.getConfigValue(SystemConfigKeyEnum.DESIGN_MODE.getKey());
            return modeStr != null ? Integer.parseInt(modeStr) : null;
        } catch (Exception e) {
            log.warn("读取设计模式配置失败，默认使用线下模式", e);
            return null;
        }
    }

    /**
     * 查询订单设计师分配历史
     *
     * @param orderId 订单ID
     * @return 分配历史列表
     */
    @Override
    public List<com.yigongbao.module.design.vo.DesignerAssignmentHistoryVO> listAssignmentHistory(Long orderId) {
        // 查询分配历史记录，按分配时间倒序
        List<com.yigongbao.module.order.entity.OrderDesignerAssignmentLogEntity> logs = assignmentLogMapper.selectList(
                new LambdaQueryWrapper<com.yigongbao.module.order.entity.OrderDesignerAssignmentLogEntity>()
                        .eq(com.yigongbao.module.order.entity.OrderDesignerAssignmentLogEntity::getOrderId, orderId)
                        .orderByDesc(com.yigongbao.module.order.entity.OrderDesignerAssignmentLogEntity::getAssignTime));
        // 转换为 VO
        OrderMainEntity order = orderMainService.getById(orderId);
        String publicOrderCode = order == null ? null : order.getPublicOrderCode();
        return logs.stream().map(log -> {
            com.yigongbao.module.design.vo.DesignerAssignmentHistoryVO vo = new com.yigongbao.module.design.vo.DesignerAssignmentHistoryVO();
            cn.hutool.core.bean.BeanUtil.copyProperties(log, vo);
            vo.setOrderCode(publicOrderCode);
            vo.setPublicOrderCode(publicOrderCode);
            return vo;
        }).collect(Collectors.toList());
    }

    /**
     * 完成设计
     * 根据 needsPhysicalDelivery 标志执行不同的校验路径：
     * - 需要实体交付：按数据包校验生产资料，含支辅具/夹板明细的订单可无包完成设计
     * - 不需要实体交付或异地打印：直接提交流程
     *
     * @param orderId 订单ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void completeDesign(Long orderId, Integer version) {
        // 根据ID查询订单实体
        OrderMainEntity order = orderMainMapper.selectByIdForUpdate(orderId);
        // 校验订单是否存在
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }

        // 检查是否存在待审核的取消申请
        if (cancelApplyService.hasPendingCancelApply(orderId)) {
            log.warn("订单存在待审核的取消申请，不允许完成设计: orderId={}", orderId);
            throw new BusinessException(ErrorCodeEnum.ORDER_CANCEL_APPLY_PENDING);
        }

        // 校验订单状态必须为设计中
        if (!FlowStatusEnum.DESIGN_IN_PROGRESS.getValue().equals(order.getStatus())) {
            log.warn("订单状态不允许完成设计: orderId={}, status={}", orderId, order.getStatus());
            throw new BusinessException(ErrorCodeEnum.ORDER_STATUS_ERROR);
        }

        // 完成设计只能由当前分配的设计师提交，和开始设计保持一致。
        Long currentUserId = StpUtil.getLoginIdAsLong();
        if (!currentUserId.equals(order.getDesignerId())) {
            log.warn("非分配设计师，无权完成设计: orderId={}, designerId={}, currentUserId={}",
                    orderId, order.getDesignerId(), currentUserId);
            throw new BusinessException(ErrorCodeEnum.ORDER_DESIGNER_MISMATCH);
        }

        int expected = version == null ? 0 : version;
        if (expected != (order.getVersion() == null ? 0 : order.getVersion())) {
            throw new BusinessException(ErrorCodeEnum.ORDER_VERSION_CONFLICT);
        }

        // 根据是否需要实体交付执行不同校验
        log.info("开始完成设计校验: orderId={}, orderType={}, needsPhysicalDelivery={}, currentStatus={}",
            orderId, order.getOrderType(), order.getNeedsPhysicalDelivery(), order.getStatus());

        List<Long> issuedScope = List.of();
        boolean physical = PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery());
        if (physical) {
            var packages = handoffPackages(orderId);
            if (packages.isEmpty() && !allowsFilelessBraceDesign(order, orderItemService.listByOrderId(orderId))) {
                throw new BusinessException(ErrorCodeEnum.DESIGN_SUBMIT_CHECK_FAILED, "请上传本次生产的打印文件数据包");
            }
            var types = qualifications.associatedTypes(packages);
            for (var pkg : packages) {
                Integer type = types.get(pkg.getId());
                if (type == null || type == 3) throw new BusinessException(ErrorCodeEnum.DESIGN_SUBMIT_CHECK_FAILED, associationIssue(type));
            }
            var routes = packages.stream().collect(Collectors.partitioningBy(pkg -> Integer.valueOf(2).equals(types.get(pkg.getId()))));
            var medicalIds = routes.get(false).stream().map(DesignPackageEntity::getId).collect(Collectors.toSet());
            if (!medicalIds.isEmpty()) {
                var medicalCheck = new SubmitCheckVO();
                String issue = checkMedicalDocuments(medicalIds, medicalCheck);
                if (issue != null) throw new BusinessException(ErrorCodeEnum.DESIGN_SUBMIT_CHECK_FAILED, issue);
            }
            for (var pkg : routes.get(true)) {
                processingApplications.archiveForCompletion(order, pkg);
            }
            issuedScope = packages.stream().map(DesignPackageEntity::getId).toList();
        }

        // 获取当前操作用户ID
        UserEntity currentUser = userService.getById(currentUserId);
        String currentUserName = currentUser != null ? currentUser.getRealName() : null;

        // 执行状态流转：设计中 → 设计完成
        TransitionResult result = flowFacade.executeFlow(orderId, FlowActionEnum.COMPLETE_DESIGN,
                FlowOperator.of(currentUserId, currentUserName), version);

        // 使用乐观锁更新订单状态和设计提交时间
        boolean updated = orderMainService.update(new LambdaUpdateWrapper<OrderMainEntity>()
                .eq(OrderMainEntity::getId, orderId)
                .and(lock -> {
                    lock.eq(OrderMainEntity::getVersion, expected);
                    if (expected == 0) lock.or().isNull(OrderMainEntity::getVersion);
                })
                .set(OrderMainEntity::getVersion, expected + 1)
                .set(OrderMainEntity::getPhase, result.getTargetPhase())
                .set(OrderMainEntity::getStatus, result.getFinalStatus())
                .set(OrderMainEntity::getDesignSubmitTime, LocalDateTime.now())
                .set(OrderMainEntity::getCurrentHandlerId, currentUserId)
                .set(OrderMainEntity::getCurrentHandlerName, currentUserName));

        if (!updated) {
            throw new BusinessException(ErrorCodeEnum.ORDER_VERSION_CONFLICT);
        }

        // 追加批次只有在用户完成全部设计校验后才收口，并只为新增数据包生成生产数据。
        List<Long> appended = packageBatchService.completeUnfinishedBatches(orderId);
        // 实体交付显式派发本次校验过的包；空集合表示本次没有投产内容。
        var dispatched = physical ? issuedScope : appended;
        eventPublisher.publishEvent(new com.yigongbao.common.event.DesignCompletedEvent(this, orderId,
                !physical && dispatched.isEmpty() ? null : dispatched));

        log.info("完成设计: orderId={}, needsPhysicalDelivery={}, {} -> {}, userId={}",
                orderId, order.getNeedsPhysicalDelivery(),
                FlowStatusEnum.DESIGN_IN_PROGRESS.getName(), FlowStatusEnum.DESIGN_COMPLETED.getName(), currentUserId);
    }

    /** 首次交接可同时含未投产原包和当前追加包。生产中追加只选当前批次。 */
    private List<DesignPackageEntity> handoffPackages(Long orderId) {
        var batch = packageBatchService.findUnfinished(orderId);
        var query = new LambdaQueryWrapper<DesignPackageEntity>().eq(DesignPackageEntity::getOrderId, orderId);
        String issued = "SELECT 1 FROM production_record r WHERE r.design_package_id=design_package.id AND r.is_deleted=0";
        if (batch == null) {
            query.isNull(DesignPackageEntity::getBatchId).notExists(issued);
        } else {
            query.and(scope -> {
                scope.eq(DesignPackageEntity::getBatchId, batch.getId());
                if (Objects.equals(batch.getSourceOrderStatus(), 2020)) {
                    scope.or(original -> original.isNull(DesignPackageEntity::getBatchId).notExists(issued));
                }
            });
        }
        var packages = designPackageMapper.selectList(query.orderByAsc(DesignPackageEntity::getId));
        if (batch != null && packages.stream().noneMatch(pkg -> Objects.equals(batch.getId(), pkg.getBatchId()))) {
            return List.of();
        }
        return packages;
    }

    /** 预检与正式交接校验同一组医疗包、每个产品分类及其最新确认版本。 */
    private boolean confirmedCurrent(Integer confirmed, Integer stale, LocalDateTime generated, LocalDateTime sourceTime) {
        return Objects.equals(confirmed, StatusConstants.CONFIRMED) && !Integer.valueOf(1).equals(stale)
                && (sourceTime == null || generated != null && !sourceTime.isAfter(generated));
    }

    private String checkMedicalDocuments(Set<Long> packageIds, SubmitCheckVO check) {
        Map<Long, LocalDateTime> sourceTimes = new java.util.HashMap<>();
        List<DesignProductEntity> products = List.of();
        List<DesignInstructionEntity> instructions = List.of();
        List<DesignDrawingEntity> drawings = List.of();
        if (!packageIds.isEmpty()) {
            designPackageMapper.selectSourceModifications(packageIds).forEach(row -> sourceTimes.put(row.packageId(), row.changedAt()));
            products = designProductMapper.selectList(new LambdaQueryWrapper<DesignProductEntity>()
                    .in(DesignProductEntity::getPackageId, packageIds));
            instructions = designInstructionMapper.selectList(new LambdaQueryWrapper<DesignInstructionEntity>()
                    .in(DesignInstructionEntity::getPackageId, packageIds)
                    .orderByDesc(DesignInstructionEntity::getVersionSeq));
            drawings = designDrawingMapper.selectList(new LambdaQueryWrapper<DesignDrawingEntity>()
                    .in(DesignDrawingEntity::getPackageId, packageIds)
                    .orderByDesc(DesignDrawingEntity::getVersionSeq));
        }
        var categories = products.stream().collect(Collectors.groupingBy(DesignProductEntity::getPackageId,
                Collectors.mapping(DesignProductEntity::getProductCategory, Collectors.toSet())));
        Map<Long, DesignInstructionEntity> latestInstructions = new java.util.HashMap<>();
        for (var instruction : instructions) {
            latestInstructions.merge(instruction.getPackageId(), instruction,
                    (a, b) -> a.getVersionSeq() >= b.getVersionSeq() ? a : b);
        }
        Map<Long, Map<String, DesignDrawingEntity>> latestDrawings = new java.util.HashMap<>();
        for (var drawing : drawings) {
            latestDrawings.computeIfAbsent(drawing.getPackageId(), key -> new java.util.HashMap<>())
                    .merge(drawing.getProductCategory(), drawing, (a, b) -> a.getVersionSeq() >= b.getVersionSeq() ? a : b);
        }
        check.setHasPrintInfo(!packageIds.isEmpty() && categories.keySet().containsAll(packageIds));
        check.setHasInstruction(!packageIds.isEmpty() && latestInstructions.keySet().containsAll(packageIds));
        check.setHasInstructionConfirmed(packageIds.stream().allMatch(id -> {
            var latest = latestInstructions.get(id);
            return latest != null && confirmedCurrent(latest.getIsConfirmed(), latest.getSourceStale(),
                    latest.getGenerateTime(), sourceTimes.get(id));
        }));
        boolean hasDrawings = Boolean.TRUE.equals(check.getHasPrintInfo());
        boolean drawingsConfirmed = true;
        for (var entry : categories.entrySet()) {
            var byCategory = latestDrawings.getOrDefault(entry.getKey(), Collections.emptyMap());
            for (var category : entry.getValue()) {
                var latest = byCategory.get(category);
                if (latest == null) hasDrawings = false;
                if (latest == null || !confirmedCurrent(latest.getIsConfirmed(), latest.getSourceStale(),
                        latest.getGenerateTime(), sourceTimes.get(entry.getKey()))) drawingsConfirmed = false;
            }
        }
        check.setHasDrawing(hasDrawings);
        check.setHasDrawingConfirmed(drawingsConfirmed);
        if (!check.getHasPrintInfo()) return "请完善数据包的打印信息";
        if (!check.getHasInstruction()) return "请生成指令单";
        if (!check.getHasDrawing()) return "请生成图纸";
        if (!check.getHasDrawingConfirmed()) return "请确认图纸";
        if (!check.getHasInstructionConfirmed()) return "请确认指令单";
        return null;
    }
}
