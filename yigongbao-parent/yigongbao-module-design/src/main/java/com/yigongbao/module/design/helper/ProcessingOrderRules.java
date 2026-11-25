package com.yigongbao.module.design.helper;

import com.yigongbao.common.constant.PhysicalDeliveryConstants;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.enums.OrderTypeEnum;
import com.yigongbao.common.exception.BusinessException;

/** 本地实体非医疗订单使用加工申请单。 */
public final class ProcessingOrderRules {
    private ProcessingOrderRules() {}

    public static boolean applies(Integer orderType, Integer delivery) {
        return OrderTypeEnum.NON_MEDICAL_DEVICE.getValue().equals(orderType)
                && PhysicalDeliveryConstants.needsProduction(delivery);
    }

    public static boolean applies(OrderMainEntity order) {
        return order != null && applies(order.getOrderType(), order.getNeedsPhysicalDelivery());
    }

    public static void requireMedicalDocumentsAllowed(OrderMainEntity order) {
        if (applies(order)) {
            throw new BusinessException(ErrorCodeEnum.DESIGN_ORDER_STATUS_NOT_ALLOWED, "非医疗器械实体订单请填写加工申请单");
        }
    }
}
