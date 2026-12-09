package com.yigongbao.module.dashboard.screen.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 设计大屏后台管理 VO 集合
 */
public final class DesignScreenAdminVO {

    private DesignScreenAdminVO() {
    }

    @Data
    public static class ErrorRecord {
        private Long id;
        private LocalDateTime occurTime;
        private String occurMonth;
        private Long designerId;
        private String designerName;
        private Long orderId;
        private String orderCode;
        private Long projectId;
        private String projectName;
        private String patientName;
        private String errorType;
        private String errorDesc;
        private String errorLevel;
        private BigDecimal deductPoints;
        private String handleMethod;
        private Long recorderId;
        private String recorderName;
        private String impactAssessment;
        private Integer sortOrder;
        private Integer visibleOnScreen;
        private LocalDateTime createTime;
        private LocalDateTime updateTime;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ErrorRecordAutofill {
        private Long orderId;
        private String orderCode;
        private String publicOrderCode;
        private String patientName;
        private Long designerId;
        private String designerName;
        private String projectName;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ImportResult {
        private Integer totalRows;
        private Integer successCount;
        private Integer failCount;
        private List<String> errors;
    }

    @Data
    public static class Notice {
        private Long id;
        private String category;
        private String categoryName;
        private String title;
        private String content;
        private Integer isTop;
        private Integer sortOrder;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private Integer status;
        private LocalDateTime createTime;
        private LocalDateTime updateTime;
    }

    @Data
    public static class Video {
        private Long id;
        private String title;
        private String description;
        private Integer sourceType;
        private String fileId;
        private String videoUrl;
        private String coverUrl;
        private Integer durationSeconds;
        private Integer sortOrder;
        private Integer status;
        private LocalDateTime createTime;
        private LocalDateTime updateTime;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Config {
        private BigDecimal overdueWarnRatio;
        private BigDecimal defaultEstimatedHours;
        private Integer onlineTtlSeconds;
        private Integer refreshIntervalSeconds;
    }
}
