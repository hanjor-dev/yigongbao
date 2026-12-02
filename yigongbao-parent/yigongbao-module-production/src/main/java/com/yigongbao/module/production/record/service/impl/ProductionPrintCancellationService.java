package com.yigongbao.module.production.record.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.module.order.dto.diff.PrintCancellationSummary;
import com.yigongbao.module.order.service.OrderPrintCancellationService;
import com.yigongbao.module.production.enums.ProcessStatusEnum;
import com.yigongbao.module.production.enums.ProductStatusEnum;
import com.yigongbao.module.production.process.entity.ProductionProcessEntity;
import com.yigongbao.module.production.process.mapper.ProductionProcessMapper;
import com.yigongbao.module.production.product.entity.ProductionProductEntity;
import com.yigongbao.module.production.product.mapper.ProductionProductMapper;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import com.yigongbao.module.production.transfer.entity.ProductionProcessTransferEntity;
import com.yigongbao.module.production.transfer.mapper.ProductionProcessTransferMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProductionPrintCancellationService implements OrderPrintCancellationService {
    private final ProductionRecordMapper records;
    private final ProductionProductMapper products;
    private final ProductionProcessMapper processes;
    private final ProductionProcessTransferMapper transfers;

    /** 提交/批准时调用方持有主单锁。详情也用当前读一次获取全批次快照。 */
    @Override
    @Transactional
    public PrintCancellationSummary inspect(Long orderId) {
        return lockTasks(orderId).summary();
    }

    private record Tasks(PrintCancellationSummary summary, List<Long> pieceIds, List<Long> processIds) {}

    private Tasks lockTasks(Long orderId) {
        var cards = records.selectList(new LambdaQueryWrapper<ProductionRecordEntity>()
                .eq(ProductionRecordEntity::getOrderId, orderId).orderByAsc(ProductionRecordEntity::getId).last("FOR UPDATE"));
        var summary = new PrintCancellationSummary();
        if (cards.isEmpty()) return new Tasks(summary, List.of(), List.of());
        var ids = cards.stream().map(ProductionRecordEntity::getId).toList();
        var items = products.selectList(new LambdaQueryWrapper<ProductionProductEntity>()
                .in(ProductionProductEntity::getProductionRecordId, ids).orderByAsc(ProductionProductEntity::getId).last("FOR UPDATE"));
        var steps = processes.selectList(new LambdaQueryWrapper<ProductionProcessEntity>()
                .in(ProductionProcessEntity::getProductionRecordId, ids).orderByAsc(ProductionProcessEntity::getId).last("FOR UPDATE"));
        var transferred = transfers.selectList(new LambdaQueryWrapper<ProductionProcessTransferEntity>()
                .select(ProductionProcessTransferEntity::getProductionRecordId)
                .in(ProductionProcessTransferEntity::getProductionRecordId, ids)
                .orderByAsc(ProductionProcessTransferEntity::getId).last("FOR UPDATE"))
                .stream().map(ProductionProcessTransferEntity::getProductionRecordId).collect(Collectors.toSet());
        var itemsByCard = items.stream().collect(Collectors.groupingBy(ProductionProductEntity::getProductionRecordId));
        var stepsByCard = steps.stream().collect(Collectors.groupingBy(ProductionProcessEntity::getProductionRecordId));
        var pendingCards = new ArrayList<PrintCancellationSummary.Card>();
        var pieceIds = new ArrayList<Long>();
        var processIds = new ArrayList<Long>();
        for (var card : cards) {
            var cardItems = itemsByCard.getOrDefault(card.getId(), List.of());
            var cardSteps = stepsByCard.getOrDefault(card.getId(), List.of());
            boolean cancelled = FlowStatusEnum.CANCELLED.getValue().equals(card.getStatus());
            var reason = blockingReason(card, cancelled, transferred.contains(card.getId()), cardItems, cardSteps);
            if (reason != null && summary.getBlockingReason() == null) {
                summary.setBlockingReason("流转卡 " + card.getRecordNo() + reason + "，无法取消本地打印");
            }
            if (cancelled || reason != null) continue;
            var snapshot = new PrintCancellationSummary.Card();
            snapshot.setId(card.getId().toString());
            snapshot.setRecordNo(card.getRecordNo());
            snapshot.setPackageId(card.getDesignPackageId().toString());
            pendingCards.add(snapshot);
            cardItems.forEach(item -> pieceIds.add(item.getId()));
            cardSteps.forEach(step -> processIds.add(step.getId()));
        }
        summary.setCards(pendingCards);
        summary.setPieceCount(pieceIds.size());
        summary.setProcessCount(processIds.size());
        return new Tasks(summary, pieceIds, processIds);
    }

    private String blockingReason(ProductionRecordEntity card, boolean cancelled, boolean transferred,
                                  List<ProductionProductEntity> items, List<ProductionProcessEntity> steps) {
        if (transferred) return "已有工序流转记录";
        if (steps.stream().anyMatch(this::started)) return "已有工序作业记录";
        if (items.stream().anyMatch(item -> worked(item, cancelled))) return "已有生产件作业记录";
        if (hasEvidence(card.getProducerId(), card.getProducerName(), card.getProcessingCenterId(), card.getProcessingCenterName())) {
            return "已被认领";
        }
        if (positive(card.getQualifiedCount()) || positive(card.getUnqualifiedCount())
                || hasEvidence(card.getPrintStartTime(), card.getPrintFinishTime(), card.getPostProcessingEndTime(),
                card.getPrintDeviceId(), card.getPrintDeviceCode(), card.getPrintDeviceName(), card.getCurrentProcess(),
                card.getMaterialBatchNo(), card.getQcId(), card.getQcName(), card.getPackTime(), card.getPackOperatorId(),
                card.getPackOperatorName(), card.getPackDeviceId(), card.getPackMaterial(), card.getPackDeviceNo(),
                card.getPackSealTemperature(), card.getPackSealTime(), card.getPackSterilizationMethod(), card.getPackSterilizationBatchNo())) {
            return "已有生产作业记录";
        }
        if (!cancelled && !FlowStatusEnum.DESIGN_COMPLETED.getValue().equals(card.getStatus())) return "已进入生产流程";
        return null;
    }

    private boolean started(ProductionProcessEntity step) {
        return !ProcessStatusEnum.PENDING.getCode().equals(step.getStatus()) || positive(step.getHasRedo())
                || hasEvidence(step.getStartTime(), step.getEndTime(), step.getOperatorId(), step.getOperatorName(),
                step.getInspectorId(), step.getInspectorName(), step.getInspectionResult(), step.getRedoRemark(),
                step.getDeviceId(), step.getDeviceNo(), step.getDeviceName(), step.getSecondaryDeviceId(),
                step.getSecondaryDeviceNo(), step.getSecondaryDeviceName(), step.getProcessParams());
    }

    private boolean worked(ProductionProductEntity item, boolean cancelled) {
        boolean untouched = ProductStatusEnum.PENDING.getCode().equals(item.getStatus())
                || cancelled && ProductStatusEnum.CANCELLED.getCode().equals(item.getStatus());
        return !untouched || hasEvidence(item.getCurrentProcessType(), item.getWeight(), item.getUdiGenerateTime(),
                item.getUdiCode(), item.getUdiDi(), item.getUdiPi(), item.getQcTime(), item.getQcUserId(),
                item.getQcResult(), item.getQcRemark(), item.getWarehouseInTime(), item.getWarehouseInUserId(),
                item.getWarehouseInRemark(), item.getWarehouseOutTime(), item.getWarehouseOutUserId(), item.getWarehouseOutRemark());
    }

    private static boolean hasEvidence(Object... fields) {
        for (Object field : fields) {
            if (field != null && !(field instanceof String text && text.isBlank())) return true;
        }
        return false;
    }

    private static boolean positive(Integer value) {
        return value != null && value > 0;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public PrintCancellationSummary softDeleteUnclaimed(Long orderId, Long applyId) {
        var tasks = lockTasks(orderId);
        var summary = tasks.summary();
        if (summary.getBlockingReason() != null) throw new BusinessException(summary.getBlockingReason());
        summary.setProtectedPackageIds(records.findPackagesWithProductionData(orderId).stream().map(String::valueOf).toList());
        var ids = summary.getCards().stream().map(card -> Long.valueOf(card.getId())).toList();
        if (ids.isEmpty()) return summary;
        int removedPieces = tasks.pieceIds().isEmpty() ? 0 : products.delete(new LambdaQueryWrapper<ProductionProductEntity>()
                .in(ProductionProductEntity::getId, tasks.pieceIds()).eq(ProductionProductEntity::getStatus, ProductStatusEnum.PENDING.getCode()));
        int removedSteps = tasks.processIds().isEmpty() ? 0 : processes.delete(new LambdaQueryWrapper<ProductionProcessEntity>()
                .in(ProductionProcessEntity::getId, tasks.processIds()).eq(ProductionProcessEntity::getStatus, ProcessStatusEnum.PENDING.getCode()));
        int removedCards = records.delete(new LambdaQueryWrapper<ProductionRecordEntity>()
                .in(ProductionRecordEntity::getId, ids).eq(ProductionRecordEntity::getOrderId, orderId)
                .eq(ProductionRecordEntity::getStatus, FlowStatusEnum.DESIGN_COMPLETED.getValue()));
        if (removedPieces != summary.getPieceCount() || removedSteps != summary.getProcessCount() || removedCards != ids.size()) {
            throw new BusinessException("申请 " + applyId + " 的生产任务已变化，请刷新后重新确认");
        }
        return summary;
    }
}
