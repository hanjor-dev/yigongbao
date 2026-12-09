package com.yigongbao.module.dashboard.screen.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 大屏底部轮播信息分类枚举
 */
@Getter
@AllArgsConstructor
public enum ScreenNoticeCategoryEnum {

    NOTICE("NOTICE", "部门通知"),
    TRAINING("TRAINING", "培训安排"),
    REGULATION("REGULATION", "行业新规"),
    KNOWLEDGE("KNOWLEDGE", "设计小知识"),
    OTHER("OTHER", "其他提醒");

    private final String code;
    private final String label;

    public static String getLabelByCode(String code) {
        if (code == null) {
            return OTHER.label;
        }
        for (ScreenNoticeCategoryEnum item : values()) {
            if (item.code.equalsIgnoreCase(code)) {
                return item.label;
            }
        }
        return code;
    }

    public static boolean isValid(String code) {
        if (code == null) {
            return false;
        }
        for (ScreenNoticeCategoryEnum item : values()) {
            if (item.code.equalsIgnoreCase(code)) {
                return true;
            }
        }
        return false;
    }
}
