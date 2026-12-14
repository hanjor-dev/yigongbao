package com.yigongbao.module.order.service;

import com.yigongbao.module.order.dto.diff.PrintCancellationSummary;

/** 调用方持有订单行锁；撤销操作参与审批的同一事务。 */
public interface OrderPrintCancellationService {
    PrintCancellationSummary inspect(Long orderId);
    PrintCancellationSummary softDeleteUnclaimed(Long orderId, Long applyId);
}
