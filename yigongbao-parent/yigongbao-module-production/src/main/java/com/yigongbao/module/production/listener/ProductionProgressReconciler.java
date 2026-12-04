package com.yigongbao.module.production.listener;

import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.record.service.IProductionRecordService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/** 多张卡可能在不同事务内同时推进，提交后按主单串行核对本次交接的进度。 */
@Component
@RequiredArgsConstructor
public class ProductionProgressReconciler {
    private final OrderMainMapper orderMapper;
    private final IProductionRecordService recordService;

    public record CardsAdvanced(Long orderId, Long batchId) {}

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void afterCommit(CardsAdvanced event) {
        if (orderMapper.selectByIdForUpdate(event.orderId()) != null) {
            recordService.reconcileOrderProductionStatus(event.orderId(), event.batchId());
        }
    }
}
