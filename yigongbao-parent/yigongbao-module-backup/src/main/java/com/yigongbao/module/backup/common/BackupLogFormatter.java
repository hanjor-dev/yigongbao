package com.yigongbao.module.backup.common;

import java.util.Locale;
import java.util.Map;

/** 线上备份模块日志值格式化器，禁止通过日志输出完整业务对象或敏感请求体。 */
public final class BackupLogFormatter {
    private static final Map<String, String> STATUS_NAMES = Map.ofEntries(
            Map.entry("ACTIVE", "有效"), Map.entry("SUSPENDED", "已暂停"),
            Map.entry("INVALIDATED", "已失效"), Map.entry("CANCELLED", "已取消"),
            Map.entry("DELETED", "已删除"), Map.entry("FORMAL", "正式订单"),
            Map.entry("DRAFT", "草稿订单"));

    private BackupLogFormatter() { }

    public static String bytes(long value) {
        double amount = value;
        String unit = "字节";
        if (value >= 1024L * 1024L * 1024L) { amount = value / (1024d * 1024d * 1024d); unit = "GB"; }
        else if (value >= 1024L * 1024L) { amount = value / (1024d * 1024d); unit = "MB"; }
        else if (value >= 1024L) { amount = value / 1024d; unit = "KB"; }
        if ("字节".equals(unit)) return value + " 字节";
        return String.format(Locale.ROOT, "%.2f %s（%d 字节）", amount, unit, value);
    }

    public static String duration(long millis) {
        if (millis < 1000L) return millis + " 毫秒";
        return String.format(Locale.ROOT, "%.2f 秒（%d 毫秒）", millis / 1000d, millis);
    }

    public static String shortHash(String value) {
        if (value == null || value.isBlank()) return "-";
        return value.substring(0, Math.min(12, value.length()));
    }

    public static String status(String value) {
        if (value == null || value.isBlank()) return "未知";
        return value + "（" + STATUS_NAMES.getOrDefault(value.toUpperCase(Locale.ROOT), "未知状态") + "）";
    }
}
