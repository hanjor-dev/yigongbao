package com.yigongbao.module.production.listener;

import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.record.service.IProductionRecordService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/** 并行设备回调各自只能看到自己的未提交更新，提交后按主单串行核对各卡。 */
@Component
@RequiredArgsConstructor
public class NonMedicalPrintReconciler {
    private final OrderMainMapper orderMapper;
    private final IProductionRecordService recordService;

    public record PrintFinished(Long orderId, Long batchId) {}

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void afterPrintCommit(PrintFinished event) {
        if (orderMapper.selectByIdForUpdate(event.orderId()) != null) {
            recordService.reconcileOrderProductionStatus(event.orderId(), event.batchId());
        }
    }
}
