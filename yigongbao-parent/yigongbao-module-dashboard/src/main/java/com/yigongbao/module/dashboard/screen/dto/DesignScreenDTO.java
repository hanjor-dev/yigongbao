package com.yigongbao.module.dashboard.screen.dto;

import jakarta.validation.constraints.*;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 设计大屏通用与展示端 DTO 集合
 */
public final class DesignScreenDTO {

    private DesignScreenDTO() {
    }

    @Data
    public static class OverviewQuery {
        private Long deptId;
        private Integer priorityLimit = 30;
        private Integer pressureChartLimit = 8;
    }

    @Data
    public static class ContentQuery {
        private String month;
    }

    @Data
    public static class ConfigUpdate {
        @DecimalMin(value = "0.1", message = "预警耗时比例不能小于0.1")
        @DecimalMax(value = "5.0", message = "预警耗时比例不能大于5.0")
        private BigDecimal overdueWarnRatio;

        @DecimalMin(value = "0", message = "默认兜底耗时不能小于0")
        private BigDecimal defaultEstimatedHours;

        @Min(value = 60, message = "在线判定时长不能小于60秒")
        @Max(value = 86400, message = "在线判定时长不能大于86400秒")
        private Integer onlineTtlSeconds;

        @Min(value = 5, message = "刷新间隔不能小于5秒")
        @Max(value = 3600, message = "刷新间隔不能大于3600秒")
        private Integer refreshIntervalSeconds;

        @Pattern(regexp = "^(today|week|month|year)$", message = "生产大屏默认维度仅支持 today/week/month/year")
        private String productionDefaultTimeRange;

        private Boolean productionAutoSwitchEnabled;

        @Min(value = 5, message = "自动切换间隔不能小于5秒")
        @Max(value = 3600, message = "自动切换间隔不能大于3600秒")
        private Integer productionAutoSwitchIntervalSeconds;
    }

    @Data
    public static class IdsRequest {
        @NotEmpty(message = "请选择要操作的记录")
        private List<Long> ids;
    }

    @Data
    public static class StatusRequest {
        @NotNull(message = "ID不能为空")
        private Long id;

        @NotNull(message = "状态不能为空")
        private Integer status;
    }

    @Data
    public static class OrderCodeRequest {
        @NotBlank(message = "订单号不能为空")
        private String orderCode;
    }

    @Data
    public static class VideoSortItem {
        @NotNull(message = "视频ID不能为空")
        private Long id;

        @NotNull(message = "排序号不能为空")
        private Integer sortOrder;
    }
}
