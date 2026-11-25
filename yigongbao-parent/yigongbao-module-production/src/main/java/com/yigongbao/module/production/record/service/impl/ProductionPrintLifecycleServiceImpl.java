package com.yigongbao.module.production.record.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.RoleCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.flow.enums.FlowActionEnum;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.module.production.enums.ProcessTypeEnum;
import com.yigongbao.module.production.constants.ProductionConstants;
import com.yigongbao.module.production.enums.ProcessStatusEnum;
import com.yigongbao.module.production.process.entity.ProductionProcessEntity;
import com.yigongbao.module.production.process.mapper.ProductionProcessMapper;
import com.yigongbao.module.production.process.service.IProductionProcessService;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import com.yigongbao.module.production.record.service.IProductionRecordService;
import com.yigongbao.module.production.record.service.ProductionPrintLifecycleService;
import com.yigongbao.module.system.user.entity.UserEntity;
import com.yigongbao.module.system.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.context.ApplicationEventPublisher;
import com.yigongbao.module.production.listener.NonMedicalPrintReconciler;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.List;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.module.production.product.mapper.ProductionProductMapper;
import com.yigongbao.module.production.product.entity.ProductionProductEntity;
import com.yigongbao.module.production.enums.ProductStatusEnum;

@Slf4j
@Service
@RequiredArgsConstructor
public class ProductionPrintLifecycleServiceImpl implements ProductionPrintLifecycleService {

    private final ProductionRecordMapper recordMapper;
    private final ProductionProcessMapper processMapper;
    private final ProductionProductMapper productMapper;
    private final IProductionProcessService processService;
    private final IProductionRecordService recordService;
    private final UserMapper userMapper;
    private final ApplicationEventPublisher events;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void forceCompletePrint(Long recordId) {
        ProductionRecordEntity record = recordMapper.selectByIdForUpdate(recordId);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        UserEntity user = userMapper.selectById(StpUtil.getLoginIdAsLong());
        if (user == null || !RoleCodeEnum.PRODUCTION_MANAGER.getCode().equals(user.getRoleCode())) {
            throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        }
        if (user.getCenterId() == null || !Objects.equals(user.getCenterId(), record.getProcessingCenterId())) {
            throw new BusinessException(ErrorCodeEnum.FORBIDDEN);
        }
        if (record.getProcessingApplicationId() == null && ProductionConstants.ORDER_TYPE_NON_MEDICAL.equals(record.getOrderType())
                && FlowStatusEnum.PRINT_COMPLETED.getValue().equals(record.getStatus())) {
            recoverLegacyCard(record, user.getId());
            return;
        }
        if (FlowStatusEnum.PRINT_COMPLETED.getValue().equals(record.getStatus())
                || (ProductionConstants.ORDER_TYPE_NON_MEDICAL.equals(record.getOrderType())
                    && FlowStatusEnum.QC_IN_PROGRESS.getValue().equals(record.getStatus()))) {
            return;
        }
        if (!FlowStatusEnum.PRINTING.getValue().equals(record.getStatus())) {
            throw new BusinessException(ErrorCodeEnum.RECORD_STATUS_ABNORMAL,
                    "只有打印中的流转卡才能强制完成打印");
        }
        completePrint(recordId, "manual-force");
    }

    private void recoverLegacyCard(ProductionRecordEntity record, Long operatorId) {
        ProductionProcessEntity print = processMapper.selectOne(new LambdaQueryWrapper<ProductionProcessEntity>()
                .eq(ProductionProcessEntity::getProductionRecordId, record.getId())
                .eq(ProductionProcessEntity::getProcessType, ProcessTypeEnum.PRINT.getCode()).last("FOR UPDATE"));
        if (print == null || !ProcessStatusEnum.COMPLETED.getCode().equals(print.getStatus()) || print.getEndTime() == null) {
            throw new BusinessException("历史卡必须有已完成的打印工序和结束时间才能补转质检");
        }
        List<ProductionProductEntity> pieces = productMapper.selectList(new LambdaQueryWrapper<ProductionProductEntity>()
                .eq(ProductionProductEntity::getProductionRecordId, record.getId()).last("FOR UPDATE"));
        List<ProductionProductEntity> active = pieces.stream()
                .filter(piece -> !ProductStatusEnum.CANCELLED.getCode().equals(piece.getStatus())).toList();
        if (active.isEmpty() || active.stream().anyMatch(piece -> !ProductStatusEnum.IN_PROCESS.getCode().equals(piece.getStatus()))) {
            throw new BusinessException("历史卡没有可进入质检的生产件，或生产件状态不一致");
        }
        int changed = recordMapper.update(null, new LambdaUpdateWrapper<ProductionRecordEntity>()
                .eq(ProductionRecordEntity::getId, record.getId())
                .eq(ProductionRecordEntity::getStatus, FlowStatusEnum.PRINT_COMPLETED.getValue())
                .set(ProductionRecordEntity::getStatus, FlowStatusEnum.QC_IN_PROGRESS.getValue())
                .set(record.getPrintFinishTime() == null, ProductionRecordEntity::getPrintFinishTime, print.getEndTime())
                .set(ProductionRecordEntity::getCurrentProcess, null)
                .set(ProductionRecordEntity::getContentUpdateTime, LocalDateTime.now()));
        if (changed != 1) throw new BusinessException("流转卡状态已变化，请刷新");
        if (record.getBatchId() == null) {
            recordService.reconcileOrderProductionStatus(record.getOrderId());
        } else {
            recordService.reconcileOrderProductionStatus(record.getOrderId(), record.getBatchId());
        }
        events.publishEvent(new NonMedicalPrintReconciler.PrintFinished(record.getOrderId(), record.getBatchId()));
        log.info("历史非器械卡补转质检: recordId={}, orderId={}, batchId={}, operatorId={}, status=3030->5010",
                record.getId(), record.getOrderId(), record.getBatchId(), operatorId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean completePrint(Long recordId, String source) {
        ProductionRecordEntity record = recordMapper.selectByIdForUpdate(recordId);
        if (record == null) {
            throw new BusinessException(ErrorCodeEnum.PRODUCTION_RECORD_NOT_FOUND);
        }
        if (!FlowStatusEnum.PRINTING.getValue().equals(record.getStatus())) {
            log.info("打印完成跳过非打印中流转卡: recordId={}, status={}, source={}",
                    recordId, record.getStatus(), source);
            return false;
        }

        LocalDateTime now = LocalDateTime.now().withNano(0);
        LocalDateTime printFinishTime = record.getPrintFinishTime() == null
                ? now : record.getPrintFinishTime().withNano(0);
        boolean nonMedical = ProductionConstants.ORDER_TYPE_NON_MEDICAL.equals(record.getOrderType());
        FlowStatusEnum target = nonMedical ? FlowStatusEnum.QC_IN_PROGRESS : FlowStatusEnum.PRINT_COMPLETED;
        LambdaUpdateWrapper<ProductionRecordEntity> wrapper = new LambdaUpdateWrapper<ProductionRecordEntity>()
                .eq(ProductionRecordEntity::getId, recordId)
                .eq(ProductionRecordEntity::getStatus, FlowStatusEnum.PRINTING.getValue())
                .set(ProductionRecordEntity::getStatus, target.getValue())
                .set(ProductionRecordEntity::getCurrentProcess, null)
                .set(ProductionRecordEntity::getContentUpdateTime, now);
        if (record.getPrintFinishTime() == null) {
            wrapper.set(ProductionRecordEntity::getPrintFinishTime, printFinishTime);
        }
        if (recordMapper.update(null, wrapper) == 0) {
            return false;
        }

        if (!nonMedical) {
            processService.schedulePostProcessing(recordId, printFinishTime);
        }
        int processUpdated = processMapper.update(null, new LambdaUpdateWrapper<ProductionProcessEntity>()
                .eq(ProductionProcessEntity::getProductionRecordId, recordId)
                .eq(ProductionProcessEntity::getProcessType, ProcessTypeEnum.PRINT.getCode())
                .set(ProductionProcessEntity::getStatus, ProcessStatusEnum.COMPLETED.getCode())
                .set(ProductionProcessEntity::getEndTime, printFinishTime));
        if (processUpdated != 1) {
            throw new BusinessException(ErrorCodeEnum.RECORD_STATUS_ABNORMAL,
                    "打印工序记录缺失或重复，无法完成打印");
        }

        if (record.getOrderId() != null) {
            if (record.getBatchId() == null) {
                recordService.triggerFlowIfAllReach(record.getOrderId(),
                        FlowStatusEnum.PRINT_COMPLETED.getValue(), FlowActionEnum.COMPLETE_PRINT);
                recordService.reconcileOrderProductionStatus(record.getOrderId());
            } else {
                recordService.triggerFlowIfAllReach(record.getOrderId(), record.getBatchId(),
                        FlowStatusEnum.PRINT_COMPLETED.getValue(), FlowActionEnum.COMPLETE_PRINT);
                recordService.reconcileOrderProductionStatus(record.getOrderId(), record.getBatchId());
            }
        }
        if (nonMedical && record.getOrderId() != null) {
            events.publishEvent(new NonMedicalPrintReconciler.PrintFinished(record.getOrderId(), record.getBatchId()));
        }
        log.info("打印完成: recordId={}, recordNo={}, orderId={}, source={}",
                recordId, record.getRecordNo(), record.getOrderId(), source);
        return true;
    }
}
