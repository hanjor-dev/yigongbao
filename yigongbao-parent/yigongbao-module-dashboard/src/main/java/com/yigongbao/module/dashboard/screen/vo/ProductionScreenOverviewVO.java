package com.yigongbao.module.dashboard.screen.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 生产信息大屏（生产监控中心）聚合响应 VO
 */
@Data
@Schema(description = "生产信息大屏总览数据")
public class ProductionScreenOverviewVO {

    @Schema(description = "服务器当前时间（yyyy-MM-dd HH:mm:ss）")
    private String serverTime;

    @Schema(description = "建议前端轮询刷新间隔（秒）")
    private Integer refreshIntervalSeconds;

    @Schema(description = "后台配置的默认查询时间维度：today / week / month / year")
    private String defaultTimeRange;

    @Schema(description = "后台配置的是否开启自动切换时间维度")
    private Boolean autoSwitchEnabled;

    @Schema(description = "后台配置的自动切换时间维度间隔（秒）")
    private Integer autoSwitchIntervalSeconds;

    @Schema(description = "生产概览（随 timeRange 变化）")
    private ProductionStatsVO stats;

    @Schema(description = "今日概况（固定今日 vs 昨日）")
    private TodayStatsVO todayStats;

    @Schema(description = "工序分布（前5道为当前实时在制，入库完成为当天）")
    private List<ProcessStepVO> processSteps;

    @Schema(description = "产能趋势柱状图（随 timeRange 变化）")
    private List<CapacityBarVO> dayCapacity;

    @Schema(description = "全国设备汇总")
    private DeviceSummaryVO deviceSummary;

    @Schema(description = "各加工中心及旗下设备状态与告警")
    private List<CenterStatusVO> centers;

    @Schema(description = "订单类型分布（随 timeRange 变化）")
    private OrderDistributionVO orderDistribution;

    @Schema(description = "核心指标（4项，随 timeRange 变化）")
    private List<CoreMetricVO> coreMetrics;

    @Schema(description = "实时工单（加急置顶，其余按最新时间倒序）")
    private List<WorkOrderVO> workOrders;

    @Data
    @Schema(description = "生产信息大屏查询参数")
    public static class OverviewQuery {
        @Schema(description = "时间范围：today / week / month / year，默认 week")
        private String timeRange;

        @Schema(description = "加工中心ID筛选（为空默认统计全部中心）")
        private Long centerId;

        @Schema(description = "实时工单返回条数，默认 10，最大 50")
        private Integer workOrderLimit;
    }

    @Data
    public static class ProductionStatsVO {
        private Long totalOrders;
        private Long urgentOrders;
        private Long totalProducts;
        private Double completionRate;
        private StatsChangesVO changes;
    }

    @Data
    public static class StatsChangesVO {
        private Double totalOrders;
        private Double urgentOrders;
        private Double totalProducts;
        private Double completionRate;
    }

    @Data
    public static class TodayStatsVO {
        private Long todayOrders;
        private Long completed;
        private Long inProgress;
        private Long urgent;
        private TodayChangesVO changes;
    }

    @Data
    public static class TodayChangesVO {
        private Double todayOrders;
        private Double completed;
        private Double inProgress;
        private Long urgent;
    }

    @Data
    public static class ProcessStepVO {
        private String name;
        private String icon;
        private String iconClass;
        private String barClass;
        private Long count;
        private Integer percentage;
    }

    @Data
    public static class CapacityBarVO {
        private String label;
        private Long value;
        private Integer height;
        private String gradient;
    }

    @Data
    public static class DeviceSummaryVO {
        private Integer online;
        private Integer running;
        private Integer offline;
    }

    @Data
    public static class CenterStatusVO {
        private Long centerId;
        private String name;
        private String status;
        private List<DeviceItemVO> devices;
        private List<String> alerts;
    }

    @Data
    public static class DeviceItemVO {
        private String deviceId;
        private String name;
        private String status;
        private String task;
    }

    @Data
    public static class OrderDistributionVO {
        private Long total;
        private Long medicalCount;
        private Long nonMedicalCount;
        private Integer medical;
        private Integer nonMedical;
    }

    @Data
    public static class CoreMetricVO {
        private String label;
        private String value;
        private String color;
    }

    @Data
    public static class WorkOrderVO {
        private String id;
        private Boolean urgent;
        private String status;
        private String progress;
        private String statusClass;
        private String productName;
        private String centerName;
    }
}
