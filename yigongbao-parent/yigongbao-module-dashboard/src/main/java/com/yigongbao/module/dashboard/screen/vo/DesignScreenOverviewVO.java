package com.yigongbao.module.dashboard.screen.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/**
 * 设计大屏实时业务数据总览 VO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DesignScreenOverviewVO {

    private String serverTime;
    private Integer refreshIntervalSeconds;
    private MainStatsVO mainStats;
    private TodayStatsVO todayStats;
    private OnlineStatsVO onlineStats;
    private List<DesignerTaskVO> designerTasks;
    private PressureChartVO pressureChart;
    private List<PriorityOrderVO> priorityOrders;
    private List<ProjectCategoryVO> projectCategories;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MainStatsVO {
        private Long pendingAuditCount;
        private BigDecimal maxPendingAuditWaitHours;
        private Long pendingDesignCount;
        private BigDecimal avgPendingDesignWaitHours;
        private Long designingCount;
        private Long designingDiffYesterday;
        private Long pendingProductionCount;
        private Long pendingDownloadCount;
        private Long pendingPrintCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TodayStatsVO {
        private Long todayNewCount;
        private Long todayUrgentCount;
        private Long todayNormalCount;
        private Long activeUrgentCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OnlineStatsVO {
        private Integer onlineCount;
        private Integer totalCount;
        private Integer totalOverdueWarningCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DesignerTaskVO {
        private Long designerId;
        private String designerName;
        private String specialtyNames;
        private String avatar;
        private Boolean online;
        private Integer designingCount;
        private Integer pendingDesignCount;
        private Integer overdueWarningCount;
        private Integer urgentCount;
        private BigDecimal totalPendingHours;
        private Integer totalPoints;
        private String pressureLevel;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PressureChartVO {
        private String highestPressureDesignerName;
        @JsonProperty("xAxis")
        private List<String> xAxis;
        private List<SeriesItemVO> series;
        private List<Integer> totalCounts;
        private List<BigDecimal> pendingHours;
        private List<Integer> points;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SeriesItemVO {
        private String name;
        private List<Integer> data;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PriorityOrderVO {
        private Integer priorityRank;
        private Long orderId;
        private String orderCode;
        private String publicOrderCode;
        private String patientName;
        private Long designerId;
        private String designerName;
        private Integer itemCount;
        private Integer isUrgent;
        private Integer status;
        private String statusName;
        private String createTime;
        private BigDecimal estimatedHours;
        private BigDecimal elapsedHours;
        private Boolean isOverdue;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ProjectCategoryVO {
        private String key;
        private String name;
        private Long count;
        private Integer sharePct;
    }
}
