package com.yigongbao.module.order.service.impl;

import com.yigongbao.common.enums.OrderTypeEnum;
import com.yigongbao.common.util.OrderDisplayCodes;
import com.yigongbao.module.order.service.OrderProductionRouteGuard;
import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yigongbao.common.constant.AuditStatusConstants;
import com.yigongbao.common.constant.StatusConstants;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.RoleCodeEnum;
import com.yigongbao.common.enums.SystemConfigKeyEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.flow.enums.FlowPhaseEnum;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.flow.facade.FlowFacade;
import com.yigongbao.flow.service.FlowOrderService;
import com.yigongbao.framework.annotation.RequirePermission;
import com.yigongbao.module.order.convert.OrderDiffCalculator;
import com.yigongbao.module.order.constant.OrderModifyObjectType;
import com.yigongbao.module.order.dto.apply.ApplyListQueryDTO;
import com.yigongbao.module.order.dto.apply.AuditApplyDTO;
import com.yigongbao.module.order.dto.diff.OrderModificationDiff;
import com.yigongbao.module.order.dto.diff.PrintCancellationSummary;
import com.yigongbao.module.order.service.OrderPrintCancellationService;
import com.yigongbao.module.order.dto.modify.ModificationLogPageQueryDTO;
import com.yigongbao.module.order.dto.modify.OrderModifyFullDTO;
import com.yigongbao.module.order.entity.OrderDraftEntity;
import com.yigongbao.module.order.entity.OrderFileEntity;
import com.yigongbao.module.order.entity.OrderItemEntity;
import com.yigongbao.module.order.entity.OrderModificationApplyEntity;
import com.yigongbao.module.order.entity.OrderModificationLogEntity;
import com.yigongbao.module.order.enums.ApplyStatusEnum;
import com.yigongbao.module.order.enums.ModifyApplyTypeEnum;
import com.yigongbao.module.order.mapper.OrderFileMapper;
import com.yigongbao.module.order.mapper.OrderItemMapper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.order.mapper.OrderModificationApplyMapper;
import com.yigongbao.module.order.mapper.OrderModificationLogMapper;
import com.yigongbao.module.order.service.OrderCancelApplyService;
import com.yigongbao.module.order.service.OrderModifyApplyService;
import com.yigongbao.module.order.service.OrderModifyFullService;
import com.yigongbao.module.order.utils.OrderModifyTimeWindowChecker;
import com.yigongbao.module.order.validator.OrderDataScopeChecker;
import com.yigongbao.module.order.validator.OrderModifyPageAccessChecker;
import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.module.basic.file.vo.FileVO;
import com.yigongbao.module.order.vo.apply.ApplyDetailVO;
import com.yigongbao.module.order.vo.apply.ApplyListItemVO;
import com.yigongbao.module.order.vo.modify.ModificationLogVO;
import com.yigongbao.module.system.config.service.ConfigService;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.service.UserService;
import com.yigongbao.common.event.OrderModifyApplyRejectedEvent;
import com.yigongbao.common.event.OrderModifyApplySubmittedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Collections;
import java.util.stream.Collectors;
import java.util.Set;

/**
 * 订单修改申请 Service 实现类
 *
 * 【设计说明】
 * - 不注入 OrderMainService，直接注入 OrderMainMapper（规避循环依赖）
 * - 医院/科室/医生的冗余字段同步统一走 OrderDataValidator.validateAndFillForModify
 *
 * @author hanjor
 * @date 2026-04-08
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrderModifyApplyServiceImpl implements OrderModifyApplyService {

    private static final Set<String> ADMIN_ROLES = Set.of(
            RoleCodeEnum.ADMIN.getCode(), RoleCodeEnum.COMPANY_ADMIN.getCode());
    private static final Set<String> BUSINESS_ROLES = Set.of(
            RoleCodeEnum.SALESMAN.getCode(), RoleCodeEnum.SALESMAN_SELF.getCode(),
            RoleCodeEnum.REGIONAL_MANAGER.getCode());
    private static final Set<String> DESIGNER_ROLES = Set.of(
            RoleCodeEnum.DESIGNER.getCode(), RoleCodeEnum.DESIGNER_MANAGER.getCode());

    private final OrderModificationLogMapper orderModificationLogMapper;
    private final OrderProductionRouteGuard productionRouteGuard;
    private final OrderPrintCancellationService printCancellationService;
    private final OrderMainMapper orderMainMapper;
    private final OrderItemMapper orderItemMapper;
    private final OrderFileMapper orderFileMapper;
    private final UserService userService;
    private final FlowFacade flowFacade;
    private final FlowOrderService flowOrderService;
    private final OrderModificationApplyMapper orderModificationApplyMapper;
    private final OrderModifyFullService orderModifyFullService;
    private final OrderDiffCalculator diffCalculator;
    private final OrderModifyTimeWindowChecker timeWindowChecker;
    private final ConfigService configService;
    private final ApplicationEventPublisher eventPublisher;
    private final OrderCancelApplyService cancelApplyService;
    private final com.yigongbao.module.order.validator.OrderDataValidator orderDataValidator;
    private final OrderDataScopeChecker orderDataScopeChecker;
    private final FileService fileService;

    // ==================== 申请审核流程方法 ====================

    /**
     * 提交修改申请（超过时间窗口时使用）
     *
     * @param orderId 订单ID
     * @param dto     完整订单修改数据
     * @return 申请ID
     * @author hanjor
     * @date 2026-06-08
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long submitApply(Long orderId, OrderModifyFullDTO dto) {
        UserEntity currentUser = checkApplicantRole();

        if (dto == null) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "修改内容不能为空");
        }

        // 查询订单是否存在
        OrderMainEntity order = orderMainMapper.selectByIdForUpdate(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }

        orderDataScopeChecker.checkOrderAccess(orderId, currentUser.getRoleCode());
        validateApplyPhase(order, currentUser.getRoleCode());
        validateDesignerOwnership(order, currentUser.getRoleCode());

        if (BUSINESS_ROLES.contains(currentUser.getRoleCode())
                && FlowPhaseEnum.ORDER.getValue().equals(order.getPhase())
                && timeWindowChecker.isWithinTimeWindow(order.getCreateTime())) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_TIME_WINDOW_EXCEEDED);
        }

        // 检查是否存在待审核的取消申请
        if (cancelApplyService.hasPendingCancelApply(orderId)) {
            log.warn("订单存在待审核的取消申请，不允许提交修改申请: orderId={}", orderId);
            throw new BusinessException(ErrorCodeEnum.ORDER_CANCEL_APPLY_PENDING);
        }

        // 检查订单所有权：只有订单创建者可以提交修改申请
        Long currentUserId = StpUtil.getLoginIdAsLong();
        if (BUSINESS_ROLES.contains(currentUser.getRoleCode())
                && !currentUserId.equals(order.getOperatorId())) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_BELONG_TO_USER);
        }

        // 检查是否存在待审核申请，避免重复提交
        if (hasPendingForLockedOrder(order)) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_APPLY_PENDING);
        }

        // 加载订单当前数据，用于计算变更差异
        List<OrderItemEntity> currentItems = orderItemMapper.selectList(
                new LambdaQueryWrapper<OrderItemEntity>()
                        .eq(OrderItemEntity::getOrderId, orderId)
        );
        List<OrderFileEntity> currentFiles = orderFileMapper.selectList(
                new LambdaQueryWrapper<OrderFileEntity>()
                        .eq(OrderFileEntity::getOrderId, orderId)
        );

        boolean cancellation = DesignPrintCancellation.requested(order, dto.getNeedsPhysicalDelivery());
        PrintCancellationSummary submitted = null;
        if (cancellation) {
            DesignPrintCancellation.requireEligible(order);
            productionRouteGuard.check(order, dto.getOrderType(), null);
            submitted = inspectUnclaimed(orderId);
        } else {
            productionRouteGuard.check(order, dto.getOrderType(), dto.getNeedsPhysicalDelivery());
        }

        // 验证账户级别限制（orderType 和 businessType）
        if (dto.getOrderType() != null && !dto.getOrderType().equals(order.getOrderType())) {
            orderDataValidator.validateOrderType(currentUserId, dto.getOrderType());
            log.info("订单类型修改申请通过账户限制验证: userId={}, orderId={}, {} -> {}",
                    currentUserId, orderId, order.getOrderType(), dto.getOrderType());
        }
        if (StrUtil.isNotBlank(dto.getBusinessType()) && !dto.getBusinessType().equals(order.getBusinessType())) {
            // 修改申请场景：审批文件传 null，如果改为试用订单且缺少审批文件会在审核时处理
            orderDataValidator.validateBusinessTypeRestrictions(
                    currentUserId, dto.getBusinessType(), dto.getApprovalFileIds());
            log.info("业务类型修改申请通过账户限制验证: userId={}, orderId={}, {} -> {}",
                    currentUserId, orderId, order.getBusinessType(), dto.getBusinessType());
        }

        // 计算新旧数据差异(用于审核预览)
        OrderDraftEntity draftOrder = new OrderDraftEntity();
        BeanUtils.copyProperties(order, draftOrder);
        OrderModificationDiff diff = diffCalculator.calculateDiff(
                draftOrder, currentItems, currentFiles, dto
        );
        if (cancellation) {
            var cancellationDiff = new OrderModificationDiff.PrintCancellation();
            cancellationDiff.setSubmitted(submitted);
            diff.setPrintCancellation(cancellationDiff);
        }

        // 创建申请记录
        OrderModificationApplyEntity apply = new OrderModificationApplyEntity();
        apply.setOrderId(orderId);
        apply.setOrderCode(order.getOrderCode());
        apply.setApplyType(ModifyApplyTypeEnum.FULL.getCode()); // 全量修改类型
        apply.setModificationContent(JSONUtil.toJsonStr(dto));
        apply.setModificationDiff(JSONUtil.toJsonStr(diff));

        // 设置申请人信息
        Long userId = StpUtil.getLoginIdAsLong();
        String userName = getCurrentUserName();
        apply.setApplyUserId(userId);
        apply.setApplyUserName(userName);
        apply.setApplyTime(LocalDateTime.now());
        apply.setApplyPhase(order.getPhase());

        // 设置过期时间（从配置读取，默认10分钟）
        String expireMinutesStr = configService.getConfigValue(
                SystemConfigKeyEnum.ORDER_MODIFY_APPLY_EXPIRE_MINUTES.getKey()
        );
        int expireMinutes = 10;
        if (StrUtil.isNotBlank(expireMinutesStr)) {
            try {
                expireMinutes = Integer.parseInt(expireMinutesStr);
            } catch (NumberFormatException e) {
                log.warn("订单修改申请过期时间配置格式错误，使用默认值: configValue={}, defaultValue=10", expireMinutesStr);
            }
        }
        apply.setExpireTime(LocalDateTime.now().plusMinutes(expireMinutes));
        apply.setStatus(ApplyStatusEnum.PENDING.getCode()); // 待审核状态

        if (orderModificationApplyMapper.insert(apply) != 1) {
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR, "修改申请保存失败");
        }

        eventPublisher.publishEvent(new OrderModifyApplySubmittedEvent(this, apply.getId(), orderId,
                order.getOrderCode(), userName, order.getOrgId(), userId));
        log.info("提交修改申请: applyId={}, orderId={}, userId={}", apply.getId(), orderId, userId);

        return apply.getId();
    }

    /**
     * 审核修改申请
     *
     * @param applyId 申请ID
     * @param dto     审核结果
     * @author hanjor
     * @date 2026-06-08
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void auditApply(Long applyId, AuditApplyDTO dto) {
        // 检查审核权限：仅设计管理员可审核
        checkAuditPermission();

        if (dto == null || dto.getResult() == null) {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "审核结果不能为空");
        }

        // 查询申请记录
        OrderModificationApplyEntity locator = orderModificationApplyMapper.selectById(applyId);
        if (locator == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND);
        }
        OrderMainEntity applyOrder = orderMainMapper.selectByIdForUpdate(locator.getOrderId());
        if (applyOrder == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }
        OrderModificationApplyEntity apply = orderModificationApplyMapper.selectByIdForUpdate(applyId);
        if (apply == null || !Objects.equals(apply.getOrderId(), applyOrder.getId())) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND);
        }

        Long currentUserId = StpUtil.getLoginIdAsLong();
        if (currentUserId.equals(apply.getApplyUserId())) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_AUDIT_NO_PERMISSION,
                    "申请人不能审批自己提交的修改申请");
        }

        // 过期申请无论是被定时任务标记，还是刚刚超过过期时间，都统一返回过期异常。
        if (ApplyStatusEnum.EXPIRED.getCode().equals(apply.getStatus())) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_APPLY_EXPIRED);
        }
        // 校验申请状态必须为待审核
        if (!ApplyStatusEnum.PENDING.getCode().equals(apply.getStatus())) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_APPLY_NOT_PENDING);
        }

        if (isExpired(apply, applyOrder.getPhase())) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_APPLY_EXPIRED);
        }
        UserEntity applyUser = userService.getById(apply.getApplyUserId());
        String applyUserRoleCode = applyUser != null ? applyUser.getRoleCode() : "";

        // 审核接口结果：1=通过，2=驳回；申请状态使用 ApplyStatusEnum 的持久化编码。
        if (AuditApplyDTO.RESULT_APPROVED == dto.getResult()) {
            validateApplyPhase(applyOrder, applyUserRoleCode);
            // 在订单锁内比对确认范围，再抢占审批并执行订单修改。
            OrderModifyFullDTO modifyDto;
            try {
                modifyDto = JSONUtil.toBean(apply.getModificationContent(), OrderModifyFullDTO.class);
            } catch (Exception e) {
                log.error("申请内容JSON解析失败: applyId={}", applyId, e);
                throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR, "申请内容格式错误");
            }

            OrderModificationDiff diff = StrUtil.isBlank(apply.getModificationDiff()) ? null
                    : JSONUtil.toBean(apply.getModificationDiff(), OrderModificationDiff.class);
            boolean marked = diff != null && diff.getPrintCancellation() != null
                    && diff.getPrintCancellation().getSubmitted() != null;
            boolean cancellation = DesignPrintCancellation.requested(applyOrder, modifyDto.getNeedsPhysicalDelivery());
            Integer originalOrderType = applyOrder.getOrderType();
            if (marked != cancellation) {
                throw new BusinessException("订单交付方式或申请记录已变化，请重新提交修改申请");
            }
            if (marked) {
                DesignPrintCancellation.requireEligible(applyOrder);
                Long owner = DESIGNER_ROLES.contains(applyUserRoleCode) ? applyOrder.getDesignerId() : applyOrder.getOperatorId();
                if (!Objects.equals(apply.getApplyUserId(), owner)) {
                    throw new BusinessException(ErrorCodeEnum.ORDER_NOT_BELONG_TO_USER);
                }
                productionRouteGuard.check(applyOrder, modifyDto.getOrderType(), null);
                verifyConfirmedCards(dto, inspectUnclaimed(apply.getOrderId()));
            }
            claimAuditApply(apply, ApplyStatusEnum.APPROVED.getCode());

            // 执行订单修改（审核场景，跳过权限校验，使用申请人作为修改人）
            orderModifyFullService.modifyOrderFull(apply.getOrderId(), modifyDto, true,
                apply.getApplyUserId(), apply.getApplyUserName(), applyUserRoleCode, apply.getId());
            if (marked) {
                PrintCancellationSummary executed = printCancellationService.softDeleteUnclaimed(apply.getOrderId(), applyId);
                verifyConfirmedCards(dto, executed);
                executed.setOriginalOrderType(originalOrderType);
                diff.getPrintCancellation().setExecuted(executed);
                apply.setModificationDiff(JSONUtil.toJsonStr(diff));
            }

            // 修改成功后，仅在订单阶段时重置审核状态（数据已变更，需要重新审核）
            if (FlowPhaseEnum.ORDER.getValue().equals(applyOrder.getPhase())) {
                LambdaUpdateWrapper<OrderMainEntity> updateWrapper = new LambdaUpdateWrapper<>();
                updateWrapper.eq(OrderMainEntity::getId, apply.getOrderId())
                        .set(OrderMainEntity::getDesignAuditStatus, AuditStatusConstants.PENDING);
                orderMainMapper.update(null, updateWrapper);
                log.info("修改申请审核通过，重置订单审核状态: orderId={}, phase={}", apply.getOrderId(), applyOrder.getPhase());
            }

            // 与数据库已抢占的结果保持一致，写入最终审核信息。
            apply.setStatus(ApplyStatusEnum.APPROVED.getCode());
        } else if (AuditApplyDTO.RESULT_REJECTED == dto.getResult()) {
            claimAuditApply(apply, ApplyStatusEnum.REJECTED.getCode());
            // 审核驳回：记录驳回原因，通知订单业务人员
            apply.setStatus(ApplyStatusEnum.REJECTED.getCode());
            apply.setAuditRemark(dto.getRemark());
            eventPublisher.publishEvent(new OrderModifyApplyRejectedEvent(this, applyId,
                    applyOrder.getOrderCode(), applyOrder.getOperatorId(), dto.getRemark()));
        } else {
            throw new BusinessException(ErrorCodeEnum.INVALID_PARAMETER, "审核结果无效");
        }

        // 记录审核人信息
        Long userId = StpUtil.getLoginIdAsLong();
        String userName = getCurrentUserName();
        apply.setAuditUserId(userId);
        apply.setAuditUserName(userName);
        apply.setAuditTime(LocalDateTime.now());

        if (orderModificationApplyMapper.updateById(apply) <= 0) {
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR, "修改申请审核信息更新失败");
        }

        // 更新原推送通知的备注（审核完成状态提示）
        String remark = AuditApplyDTO.RESULT_APPROVED == dto.getResult()
                ? "该申请已被" + userName + "审核通过"
                : "该申请已被" + userName + "审核驳回";
        eventPublisher.publishEvent(new com.yigongbao.common.event.NotificationRemarkUpdateEvent(this, "MODIFY_APPLY", applyId, "APPROVAL", remark));

        log.info("审核修改申请: applyId={}, result={}, auditUserId={}", applyId, dto.getResult(), userId);
    }

    private void claimAuditApply(OrderModificationApplyEntity apply, Integer result) {
        boolean claimed = orderModificationApplyMapper.update(null,
                new LambdaUpdateWrapper<OrderModificationApplyEntity>()
                        .eq(OrderModificationApplyEntity::getId, apply.getId())
                        .eq(OrderModificationApplyEntity::getStatus, ApplyStatusEnum.PENDING.getCode())
                        .apply("expire_time > CURRENT_TIMESTAMP(6)")
                        .eq(OrderModificationApplyEntity::getIsDeleted, StatusConstants.NOT_DELETED)
                        .set(OrderModificationApplyEntity::getStatus, result)) > 0;
        if (!claimed) {
            if (!apply.getExpireTime().isAfter(LocalDateTime.now())) {
                throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_APPLY_EXPIRED);
            }
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_APPLY_NOT_PENDING,
                    "修改申请已被其他人处理");
        }
    }

    private boolean hasPendingForLockedOrder(OrderMainEntity order) {
        orderModificationApplyMapper.expireApplicationsForOrder(order.getId(), LocalDateTime.now());
        return orderModificationApplyMapper.hasPendingForUpdate(order.getId(), order.getPhase());
    }

    private static boolean isExpired(OrderModificationApplyEntity apply, Integer currentPhase) {
        return apply.getExpireTime() == null || !apply.getExpireTime().isAfter(LocalDateTime.now())
                || (apply.getApplyPhase() != null && !Objects.equals(apply.getApplyPhase(), currentPhase));
    }

    private PrintCancellationSummary inspectUnclaimed(Long orderId) {
        PrintCancellationSummary summary = printCancellationService.inspect(orderId);
        if (StrUtil.isNotBlank(summary.getBlockingReason())) {
            throw new BusinessException(summary.getBlockingReason());
        }
        return summary;
    }

    private void verifyConfirmedCards(AuditApplyDTO dto, PrintCancellationSummary summary) {
        List<String> confirmed = dto.getConfirmedRecordIds();
        Set<String> current = summary.getCards().stream().map(PrintCancellationSummary.Card::getId).collect(Collectors.toSet());
        if (confirmed == null || confirmed.size() != current.size() || !current.equals(new java.util.HashSet<>(confirmed))) {
            throw new BusinessException("待撤流转卡范围需要确认，请刷新审批详情后重新确认");
        }
    }

    private UserEntity checkApplicantRole() {
        Long userId = StpUtil.getLoginIdAsLong();
        UserEntity user = userService.getById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCodeEnum.USER_NOT_FOUND);
        }
        if (!BUSINESS_ROLES.contains(user.getRoleCode()) && !DESIGNER_ROLES.contains(user.getRoleCode())) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_FIELD_NOT_ALLOWED,
                    "当前角色不允许提交订单修改申请");
        }
        return user;
    }

    private void validateApplyPhase(OrderMainEntity order, String roleCode) {
        Integer phase = order.getPhase();
        boolean isOrderPhase = FlowPhaseEnum.ORDER.getValue().equals(phase);
        boolean isDesignPhase = FlowPhaseEnum.DESIGN.getValue().equals(phase);
        boolean isBusinessRole = BUSINESS_ROLES.contains(roleCode);
        boolean isDesigner = DESIGNER_ROLES.contains(roleCode);

        if ((isBusinessRole && (isOrderPhase || isDesignPhase)) || (isDesigner && isDesignPhase)) {
            return;
        }
        throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_FIELD_NOT_ALLOWED,
                "当前角色或订单阶段不允许提交修改申请");
    }

    /**
     * 设计角色可以查看全部订单，但只能对分配给自己的订单发起修改申请。
     * 该校验必须在服务层执行，不能依赖前端 canApply 结果。
     */
    private void validateDesignerOwnership(OrderMainEntity order, String roleCode) {
        if (DESIGNER_ROLES.contains(roleCode)) {
            Long currentUserId = StpUtil.getLoginIdAsLong();
            if (order.getDesignerId() == null || !currentUserId.equals(order.getDesignerId())) {
                log.warn("设计角色不能修改非本人订单: orderId={}, designerId={}, currentUserId={}",
                        order.getId(), order.getDesignerId(), currentUserId);
                throw new BusinessException(ErrorCodeEnum.ORDER_DESIGNER_MISMATCH);
            }
        }
    }

    /**
     * 检查审核权限（设计管理员允许）
     */
    private void checkAuditPermission() {
        Long userId = StpUtil.getLoginIdAsLong();
        UserEntity user = userService.getById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCodeEnum.USER_NOT_FOUND);
        }
        if (!RoleCodeEnum.DESIGNER_MANAGER.getCode().equals(user.getRoleCode())) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_AUDIT_NO_PERMISSION);
        }
    }

    // ==================== 查询方法 ====================

    /**
     * 查询修改申请列表
     *
     * @param dto 查询条件
     * @return 分页列表
     */
    @Override
    @RequirePermission("order:ModifyApply")
    public IPage<ApplyListItemVO> listApplies(ApplyListQueryDTO dto) {
        // 构建分页查询条件
        Page<OrderModificationApplyEntity> page = new Page<>(dto.getPageNum(), dto.getPageSize());
        LambdaQueryWrapper<OrderModificationApplyEntity> wrapper = new LambdaQueryWrapper<OrderModificationApplyEntity>()
                .apply(dto.getStatus() != null, EFFECTIVE_STATUS_FILTER, dto.getStatus())
                .and(StrUtil.isNotBlank(dto.getOrderCode()), w -> w
                        .apply("order_id IN (SELECT id FROM order_main WHERE is_deleted = 0 AND public_order_code LIKE CONCAT('%', {0}, '%'))", dto.getOrderCode()))
                .like(StrUtil.isNotBlank(dto.getApplyUserName()), OrderModificationApplyEntity::getApplyUserName, dto.getApplyUserName())
                .ge(dto.getApplyTimeStart() != null, OrderModificationApplyEntity::getApplyTime, dto.getApplyTimeStart())
                .le(dto.getApplyTimeEnd() != null, OrderModificationApplyEntity::getApplyTime, dto.getApplyTimeEnd())
                .orderByDesc(OrderModificationApplyEntity::getApplyTime);

        // 执行查询并转换为VO
        IPage<OrderModificationApplyEntity> entityPage = orderModificationApplyMapper.selectPage(page, wrapper);
        Map<Long, OrderMainEntity> orders = loadApplyOrders(entityPage.getRecords());
        return entityPage.convert(entity -> toApplyListItemVO(entity, orders.get(entity.getOrderId())));
    }

    /**
     * 查询修改申请详情
     *
     * @param applyId 申请ID
     * @return 申请详情
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ApplyDetailVO getApplyDetail(Long applyId) {
        // 检查权限：仅设计管理员可查看申请详情
        checkAuditPermission();

        // 查询申请记录
        OrderModificationApplyEntity apply = orderModificationApplyMapper.selectById(applyId);
        if (apply == null) {
            throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND);
        }

        OrderMainEntity order = null;
        if (ApplyStatusEnum.PENDING.getCode().equals(apply.getStatus())) {
            order = orderMainMapper.selectByIdForUpdate(apply.getOrderId());
            if (order == null) {
                throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
            }
            apply = orderModificationApplyMapper.selectByIdForUpdate(applyId);
            if (apply == null || !Objects.equals(apply.getOrderId(), order.getId())) {
                throw new BusinessException(ErrorCodeEnum.DATA_NOT_FOUND);
            }
        }
        // 组装详情VO，包含变更差异对比
        ApplyDetailVO vo = new ApplyDetailVO();
        vo.setApplyId(apply.getId());
        vo.setOrderId(apply.getOrderId());
        if (order == null && apply.getOrderId() != null) {
            order = orderMainMapper.selectById(apply.getOrderId());
        }
        vo.setOrderCode(order == null ? null : order.getPublicOrderCode());
        vo.setPublicOrderCode(order == null ? null : order.getPublicOrderCode());
        vo.setApplyUserName(apply.getApplyUserName());
        vo.setApplyTime(apply.getApplyTime());
        vo.setExpireTime(apply.getExpireTime());
        Integer effectiveStatus = effectiveStatus(apply, order);
        vo.setStatus(effectiveStatus);
        vo.setStatusDesc(getStatusDesc(effectiveStatus));

        try {
            OrderModificationDiff diff = JSONUtil.toBean(apply.getModificationDiff(), OrderModificationDiff.class);
            restoreOrderTypeDisplays(diff);
            enrichFileDiffNames(diff, order);
            vo.setDiff(diff);
        } catch (Exception e) {
            log.error("申请差异JSON解析失败: applyId={}, diff={}", applyId, apply.getModificationDiff(), e);
            throw new BusinessException(ErrorCodeEnum.SYSTEM_ERROR, "申请数据格式错误");
        }

        if (ApplyStatusEnum.PENDING.getCode().equals(vo.getStatus()) && vo.getDiff() != null
                && vo.getDiff().getPrintCancellation() != null && vo.getDiff().getPrintCancellation().getSubmitted() != null) {
            vo.setCurrentPrintCancellation(printCancellationService.inspect(apply.getOrderId()));
        }
        return vo;
    }

    private void restoreOrderTypeDisplays(OrderModificationDiff diff) {
        if (diff == null || diff.getInfoFields() == null) return;
        for (var field : diff.getInfoFields()) {
            if (field != null && "orderType".equals(field.getFieldName())) {
                field.setOldDisplay(OrderTypeEnum.displayNameOf(field.getOldValue(), field.getOldDisplay()));
                field.setNewDisplay(OrderTypeEnum.displayNameOf(field.getNewValue(), field.getNewDisplay()));
            }
        }
    }

    /** 将差异中的文件ID转换为文件原始名称，文件不存在时保留ID便于追溯。 */
    private void enrichFileDiffNames(OrderModificationDiff diff, OrderMainEntity order) {
        if (diff == null || fileService == null) {
            return;
        }
        List<String> fileIds = new ArrayList<>();
        addFileIds(fileIds, diff.getImageData());
        addFileIds(fileIds, diff.getImageReport());
        addFileIds(fileIds, diff.getApprovalFile());
        if (fileIds.isEmpty()) {
            return;
        }
        Map<String, String> fileNameMap = new HashMap<>();
        for (FileVO file : fileService.listByIds(fileIds)) {
            if (file != null && file.getId() != null && StrUtil.isNotBlank(file.getFileName())) {
                fileNameMap.put(file.getId(), order == null ? "附件" : OrderDisplayCodes.fileName(
                        file.getFileName(), order.getOrderCode(), order.getPublicOrderCode()));
            }
        }
        replaceFileNames(diff.getImageData(), fileNameMap);
        replaceFileNames(diff.getImageReport(), fileNameMap);
        replaceFileNames(diff.getApprovalFile(), fileNameMap);
    }

    private void addFileIds(List<String> fileIds, com.yigongbao.module.order.dto.diff.ImageDiff imageDiff) {
        if (imageDiff == null) {
            return;
        }
        if (imageDiff.getAdded() != null) {
            fileIds.addAll(imageDiff.getAdded());
        }
        if (imageDiff.getDeleted() != null) {
            fileIds.addAll(imageDiff.getDeleted());
        }
    }

    private void replaceFileNames(com.yigongbao.module.order.dto.diff.ImageDiff imageDiff,
                                  Map<String, String> fileNameMap) {
        if (imageDiff == null) {
            return;
        }
        imageDiff.setAdded(replaceFileNames(imageDiff.getAdded(), fileNameMap));
        imageDiff.setDeleted(replaceFileNames(imageDiff.getDeleted(), fileNameMap));
    }

    private List<String> replaceFileNames(List<String> fileIds, Map<String, String> fileNameMap) {
        if (fileIds == null) {
            return null;
        }
        List<String> names = new ArrayList<>(fileIds.size());
        for (String fileId : fileIds) {
            names.add(fileNameMap.getOrDefault(fileId, fileId));
        }
        return names;
    }

    /**
     * 查询我的修改申请列表（业务员）
     *
     * @param dto 查询条件
     * @return 分页列表
     */
    @Override
    public IPage<ApplyListItemVO> myListApplies(ApplyListQueryDTO dto) {
        // 获取当前用户ID，仅查询本人提交的申请
        Long userId = StpUtil.getLoginIdAsLong();

        // 构建查询条件：过滤申请人为当前用户
        Page<OrderModificationApplyEntity> page = new Page<>(dto.getPageNum(), dto.getPageSize());
        LambdaQueryWrapper<OrderModificationApplyEntity> wrapper = new LambdaQueryWrapper<OrderModificationApplyEntity>()
                .eq(OrderModificationApplyEntity::getApplyUserId, userId)
                .apply(dto.getStatus() != null, EFFECTIVE_STATUS_FILTER, dto.getStatus())
                .and(StrUtil.isNotBlank(dto.getOrderCode()), w -> w
                        .apply("order_id IN (SELECT id FROM order_main WHERE is_deleted = 0 AND public_order_code LIKE CONCAT('%', {0}, '%'))", dto.getOrderCode()))
                .ge(dto.getApplyTimeStart() != null, OrderModificationApplyEntity::getApplyTime, dto.getApplyTimeStart())
                .le(dto.getApplyTimeEnd() != null, OrderModificationApplyEntity::getApplyTime, dto.getApplyTimeEnd())
                .orderByDesc(OrderModificationApplyEntity::getApplyTime);

        // 执行查询并转换为VO
        IPage<OrderModificationApplyEntity> entityPage = orderModificationApplyMapper.selectPage(page, wrapper);
        Map<Long, OrderMainEntity> orders = loadApplyOrders(entityPage.getRecords());
        return entityPage.convert(entity -> toApplyListItemVO(entity, orders.get(entity.getOrderId())));
    }

    /**
     * 根据ID查询申请实体（内部使用）
     *
     * @param applyId 申请ID
     * @return 申请实体
     */
    @Override
    public OrderModificationApplyEntity getApplyEntityById(Long applyId) {
        return orderModificationApplyMapper.selectById(applyId);
    }

    /**
     * 全量修改订单（带时间窗口检查）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Integer modifyOrderFullV2(Long orderId, OrderModifyFullDTO dto) {
        Long currentUserId = StpUtil.getLoginIdAsLong();
        UserEntity currentUser = userService.getById(currentUserId);
        if (currentUser == null) {
            throw new BusinessException(ErrorCodeEnum.USER_NOT_FOUND);
        }

        OrderMainEntity order = orderMainMapper.selectByIdForUpdate(orderId);
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }

        String roleCode = currentUser.getRoleCode();
        // 在做阶段和时间窗口判断前校验访问权限；设计角色采用订单列表的全量可见规则。
        orderDataScopeChecker.checkOrderAccess(orderId, roleCode);

        boolean isAdmin = ADMIN_ROLES.contains(roleCode);
        boolean isBusinessRole = BUSINESS_ROLES.contains(roleCode);
        boolean isDesigner = DESIGNER_ROLES.contains(roleCode);
        boolean isOrderPhase = FlowPhaseEnum.ORDER.getValue().equals(order.getPhase());
        boolean isDesignPhase = FlowPhaseEnum.DESIGN.getValue().equals(order.getPhase());
        boolean isDataAuditRejected = isOrderPhase
                && FlowStatusEnum.DATA_AUDIT_REJECTED.getValue().equals(order.getStatus());

        if (!isAdmin && !isBusinessRole && !isDesigner) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_FIELD_NOT_ALLOWED,
                    "当前角色不允许修改订单");
        }
        if (isDesigner && !isDesignPhase) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_FIELD_NOT_ALLOWED,
                    "设计师仅可在设计阶段提交修改申请");
        }
        validateDesignerOwnership(order, roleCode);
        if (isBusinessRole && !isOrderPhase && !isDesignPhase) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_FIELD_NOT_ALLOWED,
                    "当前订单阶段不允许业务角色修改");
        }

        // 仅对新增的“审核驳回后绕过时间窗口”场景校验业务员归属，避免改变既有窗口内直接修改规则。
        if (isDataAuditRejected && isBusinessRole
                && !Objects.equals(currentUserId, order.getOperatorId())) {
            log.warn("审核驳回订单只能由负责业务员直接修改: orderId={}, operatorId={}, currentUserId={}",
                    orderId, order.getOperatorId(), currentUserId);
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_BELONG_TO_USER);
        }

        // 修改申请和取消申请不能与直接修改并行，避免申请内容与订单当前数据互相覆盖。
        if (hasPendingForLockedOrder(order)) {
            throw new BusinessException(ErrorCodeEnum.ORDER_MODIFY_APPLY_PENDING,
                    "订单存在待审核修改申请，不允许直接修改");
        }
        if (cancelApplyService.hasPendingCancelApply(orderId)) {
            throw new BusinessException(ErrorCodeEnum.ORDER_CANCEL_APPLY_PENDING,
                    "订单存在待审核取消申请，不允许直接修改");
        }

        boolean withinWindow = isBusinessRole && isOrderPhase
                && timeWindowChecker.isWithinTimeWindow(order.getCreateTime());
        boolean directModifyAfterAuditReject = isBusinessRole && isDataAuditRejected;
        if (isAdmin || withinWindow || directModifyAfterAuditReject) {
            if (dto != null && DesignPrintCancellation.requested(order, dto.getNeedsPhysicalDelivery())) {
                throw new BusinessException("取消本地打印须由订单业务人员或负责设计师在设计阶段提交修改申请");
            }
            if (withinWindow && !directModifyAfterAuditReject
                    && !timeWindowChecker.isWithinTimeWindow(order.getCreateTime())) {
                log.info("订单修改窗口在执行前已超时，转为申请: orderId={}", orderId);
                return -1;
            }
            if (directModifyAfterAuditReject) {
                log.info("订单数据审核驳回，允许业务员绕过时间窗口直接修改: orderId={}, userId={}",
                        orderId, currentUserId);
            } else {
                log.info("订单在时间窗口内，直接修改: orderId={}, createTime={}", orderId, order.getCreateTime());
            }
            orderModifyFullService.modifyOrderFull(orderId, dto);
            return 1;
        } else {
            log.warn("订单超出时间窗口，需提交申请: orderId={}, createTime={}", orderId, order.getCreateTime());
            return -1;
        }
    }

    /**
     * 查询订单的修改留痕记录（分页）
     *
     * @param orderId 订单ID
     * @param dto     查询参数
     * @return 分页列表
     */
    @Override
    public IPage<ModificationLogVO> listModificationLogs(Long orderId, ModificationLogPageQueryDTO dto) {
        Page<OrderModificationLogEntity> page = new Page<>(dto.getPageNum(), dto.getPageSize());
        LambdaQueryWrapper<OrderModificationLogEntity> wrapper =
                new LambdaQueryWrapper<OrderModificationLogEntity>()
                        .eq(OrderModificationLogEntity::getOrderId, orderId)
                        .eq(StrUtil.isNotBlank(dto.getFieldName()),
                                OrderModificationLogEntity::getFieldName, dto.getFieldName())
                        .orderByDesc(OrderModificationLogEntity::getCreateTime);
        IPage<OrderModificationLogEntity> entityPage = orderModificationLogMapper.selectPage(page, wrapper);
        Map<Long, String> publicOrderCodes = loadPublicOrderCodesFromLogs(entityPage.getRecords());
        return entityPage.convert(entity -> toLogVO(entity, publicOrderCodes.get(entity.getOrderId())));
    }

    // ==================== 通用辅助方法 ====================

    /**
     * 记录修改留痕
     */
    private void recordModificationLog(Long orderId, String orderCode, Long applyId,
            String fieldName, String fieldLabel, Object oldValue, Object newValue,
            Long modifierId, String modifierName) {
        if (Objects.equals(oldValue, newValue)) {
            return;
        }
        OrderModificationLogEntity logEntity = new OrderModificationLogEntity();
        logEntity.setOrderId(orderId);
        logEntity.setOrderCode(orderCode);
        logEntity.setApplyId(applyId);
        logEntity.setFieldName(fieldName);
        logEntity.setFieldLabel(fieldLabel);
        logEntity.setOldValue(oldValue != null ? oldValue.toString() : null);
        logEntity.setNewValue(newValue != null ? newValue.toString() : null);
        logEntity.setModifierId(modifierId);
        logEntity.setModifierName(modifierName);
        orderModificationLogMapper.insert(logEntity);
    }

    /**
     * 获取当前登录用户姓名
     */
    private String getCurrentUserName() {
        try {
            Long userId = StpUtil.getLoginIdAsLong();
            UserEntity user = userService.getById(userId);
            return user != null ? user.getRealName() : null;
        } catch (Exception e) {
            log.warn("获取当前用户姓名失败", e);
            return null;
        }
    }

    @Override
    public boolean hasPendingApply(Long orderId) {
        // 定时任务存在执行间隔，查询前实时回收已过期/阶段已变化的申请，避免陈旧 PENDING 阻塞后续操作。
        orderModificationApplyMapper.expireApplicationsForOrder(orderId, LocalDateTime.now());
        return orderModificationApplyMapper.selectCount(
                new LambdaQueryWrapper<OrderModificationApplyEntity>()
                        .eq(OrderModificationApplyEntity::getOrderId, orderId)
                        .eq(OrderModificationApplyEntity::getStatus, ApplyStatusEnum.PENDING.getCode())
                        .eq(OrderModificationApplyEntity::getIsDeleted, StatusConstants.NOT_DELETED)
        ) > 0;
    }

    @Override
    public boolean canApply(Long orderId) {
        Long currentUserId = StpUtil.getLoginIdAsLong();
        UserEntity currentUser = userService.getById(currentUserId);
        if (currentUser == null) {
            throw new BusinessException(ErrorCodeEnum.USER_NOT_FOUND);
        }

        // 锁定订单，使待审核申请检查与后续订单修改处于同一事务内，避免并发提交申请和直接修改。
        OrderMainEntity order = orderMainMapper.selectByIdForUpdate(orderId);
        if (order == null) {
            order = orderMainMapper.selectById(orderId);
        }
        if (order == null) {
            throw new BusinessException(ErrorCodeEnum.ORDER_NOT_FOUND);
        }

        orderDataScopeChecker.checkOrderAccess(orderId, currentUser.getRoleCode());
        return OrderModifyPageAccessChecker.canApply(
                order,
                currentUser.getRoleCode(),
                currentUserId,
                hasPendingApply(orderId),
                cancelApplyService.hasPendingCancelApply(orderId));
    }

    // ==================== Entity → VO 转换 ====================

    private ModificationLogVO toLogVO(OrderModificationLogEntity entity) {
        return toLogVO(entity, loadPublicOrderCodesFromLogs(List.of(entity)).get(entity.getOrderId()));
    }

    private ModificationLogVO toLogVO(OrderModificationLogEntity entity, String publicOrderCode) {
        ModificationLogVO vo = new ModificationLogVO();
        BeanUtils.copyProperties(entity, vo);
        vo.setOrderCode(publicOrderCode);
        vo.setPublicOrderCode(publicOrderCode);
        if (OrderModifyObjectType.ORDER_INFO.equals(entity.getFieldName())) {
            vo.setOldValue(restoreLoggedOrderType(entity.getOldValue()));
            vo.setNewValue(restoreLoggedOrderType(entity.getNewValue()));
        }
        vo.setOldValue(OrderDisplayCodes.fileName(
                vo.getOldValue(), entity.getOrderCode(), publicOrderCode));
        vo.setNewValue(OrderDisplayCodes.fileName(
                vo.getNewValue(), entity.getOrderCode(), publicOrderCode));
        return vo;
    }

    private static String restoreLoggedOrderType(String text) {
        // diffOrderInfo 将订单类型写在首项，其后的评估意见等字段可能含有相同字样。
        String prefix = "订单类型=";
        if (text == null || !text.startsWith(prefix)) return text;
        int end = text.indexOf('，');
        if (end < 0) end = text.length();
        String stored = text.substring(prefix.length(), end);
        String display = switch (stored) {
            case "机构类型" -> OrderTypeEnum.MEDICAL_DEVICE.getDesc();
            case "机构编码前缀" -> OrderTypeEnum.NON_MEDICAL_DEVICE.getDesc();
            default -> OrderTypeEnum.displayNameOf(stored, stored);
        };
        return prefix + display + text.substring(end);
    }

    private Map<Long, String> loadPublicOrderCodesFromLogs(List<OrderModificationLogEntity> logs) {
        List<Long> orderIds = logs.stream()
                .map(OrderModificationLogEntity::getOrderId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (orderIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return orderMainMapper.selectBatchIds(orderIds).stream()
                .filter(order -> order.getPublicOrderCode() != null)
                .collect(Collectors.toMap(OrderMainEntity::getId, OrderMainEntity::getPublicOrderCode, (a, b) -> a));
    }

    private static final String EFFECTIVE_STATUS_FILTER = """
            (CASE WHEN status = 1 AND (expire_time IS NULL OR expire_time <= CURRENT_TIMESTAMP(6)
                OR (apply_phase IS NOT NULL AND NOT EXISTS (SELECT 1 FROM order_main o
                    WHERE o.id = order_modification_apply.order_id AND o.phase = order_modification_apply.apply_phase)))
             THEN 4 ELSE status END) = {0}
            """;

    private static Integer effectiveStatus(OrderModificationApplyEntity entity, OrderMainEntity order) {
        if (ApplyStatusEnum.PENDING.getCode().equals(entity.getStatus())
                && isExpired(entity, order == null ? null : order.getPhase())) {
            return ApplyStatusEnum.EXPIRED.getCode();
        }
        return entity.getStatus();
    }

    private ApplyListItemVO toApplyListItemVO(OrderModificationApplyEntity entity, OrderMainEntity order) {
        ApplyListItemVO vo = new ApplyListItemVO();
        vo.setApplyId(entity.getId());
        vo.setOrderId(entity.getOrderId());
        vo.setOrderCode(order == null ? null : order.getPublicOrderCode());
        vo.setPublicOrderCode(order == null ? null : order.getPublicOrderCode());
        vo.setApplyUserName(entity.getApplyUserName());
        vo.setApplyTime(entity.getApplyTime());
        vo.setExpireTime(entity.getExpireTime());
        vo.setStatus(effectiveStatus(entity, order));
        vo.setStatusDesc(getStatusDesc(vo.getStatus()));

        if (StrUtil.isNotBlank(entity.getModificationDiff())) {
            try {
                OrderModificationDiff diff =
                    JSONUtil.toBean(entity.getModificationDiff(), OrderModificationDiff.class);
                int changeCount = 0;
                if (diff.getInfoFields() != null) changeCount += diff.getInfoFields().size();
                if (diff.getItems() != null && diff.getItems().isChanged()) changeCount++;
                if (diff.getImageData() != null && diff.getImageData().isChanged()) changeCount++;
                if (diff.getImageReport() != null && diff.getImageReport().isChanged()) changeCount++;
                if (diff.getApprovalFile() != null && diff.getApprovalFile().isChanged()) changeCount++;
                vo.setChangeCount(changeCount);
                vo.setChangeSummary(buildChangeSummary(diff));
            } catch (Exception e) {
                log.warn("申请差异JSON解析失败，跳过统计: applyId={}, diff={}", entity.getId(), entity.getModificationDiff());
                vo.setChangeCount(0);
                vo.setChangeSummary("数据格式错误");
            }
        }

        return vo;
    }

    private Map<Long, OrderMainEntity> loadApplyOrders(List<OrderModificationApplyEntity> applies) {
        List<Long> orderIds = applies.stream()
                .map(OrderModificationApplyEntity::getOrderId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (orderIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return orderMainMapper.selectBatchIds(orderIds).stream()
                .collect(Collectors.toMap(OrderMainEntity::getId, order -> order));
    }

    private String getStatusDesc(Integer status) {
        if (status == null) return "未知";
        return switch (status) {
            case 1 -> "待审核";
            case 2 -> "已通过";
            case 3 -> "已驳回";
            case 4 -> "已过期";
            default -> "未知";
        };
    }

    private String buildChangeSummary(OrderModificationDiff diff) {
        List<String> parts = new ArrayList<>();
        if (diff.getInfoFields() != null && !diff.getInfoFields().isEmpty()) {
            parts.add("基础信息");
        }
        if (diff.getImageData() != null && diff.getImageData().isChanged()) {
            parts.add("影像数据");
        }
        if (diff.getImageReport() != null && diff.getImageReport().isChanged()) {
            parts.add("影像报告");
        }
        if (diff.getApprovalFile() != null && diff.getApprovalFile().isChanged()) {
            parts.add("审批文件");
        }
        if (diff.getItems() != null && diff.getItems().isChanged()) {
            parts.add("重建项目");
        }
        return parts.isEmpty() ? "无变更" : String.join("、", parts);
    }
}
