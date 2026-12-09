package com.yigongbao.module.dashboard.screen.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/**
 * 设计大屏运营展示内容 VO（出错表、底部轮播、教学视频）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DesignScreenContentVO {

    private String errorMonth;
    private ErrorSummaryVO errorSummary;
    private List<ScreenErrorRecordVO> errorRecords;
    private List<ScreenNoticeVO> notices;
    private List<ScreenVideoVO> videos;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ErrorSummaryVO {
        private Integer totalCount;
        private BigDecimal totalDeductPoints;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ScreenErrorRecordVO {
        private Long id;
        private Integer seqNo;
        private String occurTime;
        private Long designerId;
        private String designerName;
        private String projectName;
        private String orderCode;
        private String patientName;
        private String errorType;
        private String errorDesc;
        private String errorLevel;
        private BigDecimal deductPoints;
        private String handleMethod;
        private String recorderName;
        private String impactAssessment;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ScreenNoticeVO {
        private Long id;
        private String category;
        private String categoryName;
        private String title;
        private String content;
        private Integer isTop;
        private String publishDate;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ScreenVideoVO {
        private Long id;
        private String title;
        private String description;
        private Integer sourceType;
        private String videoUrl;
        private String coverUrl;
        private Integer durationSeconds;
        private Integer sortOrder;
    }
}
