package com.yigongbao.module.order.service.impl;

import com.yigongbao.common.constant.PhysicalDeliveryConstants;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.exception.BusinessException;
import com.yigongbao.flow.enums.FlowPhaseEnum;
import com.yigongbao.flow.enums.FlowStatusEnum;
import java.util.Objects;

final class DesignPrintCancellation {
    private DesignPrintCancellation() {}

    static boolean requested(OrderMainEntity order, Integer target) {
        return Objects.equals(order.getNeedsPhysicalDelivery(), PhysicalDeliveryConstants.NEEDS_PHYSICAL_DELIVERY)
                && Objects.equals(target, PhysicalDeliveryConstants.NO_PHYSICAL_DELIVERY);
    }

    static void requireEligible(OrderMainEntity order) {
        Integer status = order.getStatus();
        if (!FlowPhaseEnum.DESIGN.getValue().equals(order.getPhase())
                || !(FlowStatusEnum.PENDING_DESIGN.getValue().equals(status)
                    || FlowStatusEnum.DESIGN_IN_PROGRESS.getValue().equals(status)
                    || FlowStatusEnum.DESIGN_COMPLETED.getValue().equals(status))) {
            throw new BusinessException("仅待设计、设计中或设计完成的订单可申请取消本地打印");
        }
    }
}
