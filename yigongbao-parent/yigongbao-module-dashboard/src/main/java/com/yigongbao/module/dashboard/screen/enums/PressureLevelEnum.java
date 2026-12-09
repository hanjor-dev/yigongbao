package com.yigongbao.module.dashboard.screen.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 设计师工作压力等级
 */
@Getter
@AllArgsConstructor
public enum PressureLevelEnum {

    LOW("LOW", "轻松"),
    MEDIUM("MEDIUM", "适中"),
    HIGH("HIGH", "高负载");

    private final String code;
    private final String label;

    public static PressureLevelEnum fromHoursAndOverdue(double pendingHours, int overdueCount) {
        if (overdueCount > 0 || pendingHours >= 16.0) {
            return HIGH;
        }
        if (pendingHours >= 8.0) {
            return MEDIUM;
        }
        return LOW;
    }
}
