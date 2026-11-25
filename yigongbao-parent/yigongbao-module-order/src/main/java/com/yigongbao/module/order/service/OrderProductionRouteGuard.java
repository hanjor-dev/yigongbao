package com.yigongbao.module.order.service;

import com.yigongbao.common.constant.PhysicalDeliveryConstants;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.exception.BusinessException;
import java.util.Objects;

public interface OrderProductionRouteGuard {
    boolean hasProductionData(Long orderId);

    static boolean changesRoute(OrderMainEntity order, Integer type, Integer delivery) {
        boolean before = PhysicalDeliveryConstants.needsProduction(order.getNeedsPhysicalDelivery());
        boolean after = delivery == null ? before : PhysicalDeliveryConstants.needsProduction(delivery);
        return before != after || (before && type != null && !Objects.equals(type, order.getOrderType()));
    }

    default void check(OrderMainEntity order, Integer type, Integer delivery) {
        if (changesRoute(order, type, delivery) && hasProductionData(order.getId())) {
            throw new BusinessException("订单已有生产资料，无法变更订单类型或实体生产方式");
        }
    }
}
