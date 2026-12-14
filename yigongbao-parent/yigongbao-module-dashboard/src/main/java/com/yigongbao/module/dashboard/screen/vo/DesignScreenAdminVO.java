package com.yigongbao.module.dashboard.screen.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 设计大屏后台管理 VO 集合
 */
public final class DesignScreenAdminVO {

    private DesignScreenAdminVO() {
    }

    @Data
    public static class Schedule {
        private Long id;
        private LocalDate scheduleDate;
        private String scheduleTime;
        private String deptName;
        private String taskContent;
        private String taskStatus;
        private String taskStatusName;
        private Integer sortOrder;
        private Integer status;
        private LocalDateTime createTime;
        private LocalDateTime updateTime;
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
        private String productionDefaultTimeRange;
        private Boolean productionAutoSwitchEnabled;
        private Integer productionAutoSwitchIntervalSeconds;
    }
}
