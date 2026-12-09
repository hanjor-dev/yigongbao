package com.yigongbao.module.dashboard.screen.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 设计师出错信息台账 DTO 集合
 */
public final class ErrorRecordDTO {

    private ErrorRecordDTO() {
    }

    @Data
    public static class PageQuery {
        private Integer current = 1;
        private Integer size = 20;
        private String occurMonth;
        private String designerName;
        private String errorType;
        private String errorLevel;
        private Integer visibleOnScreen;
        private String keyword;
    }

    @Data
    public static class Save {
        private Long id;

        @NotNull(message = "发生时间不能为空")
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
        private LocalDateTime occurTime;

        private Long designerId;

        @NotBlank(message = "设计师姓名不能为空")
        private String designerName;

        private Long orderId;
        private String orderCode;
        private Long projectId;
        private String projectName;
        private String patientName;

        @NotBlank(message = "错误类型不能为空")
        private String errorType;

        @NotBlank(message = "犯错情况描述不能为空")
        private String errorDesc;

        @NotBlank(message = "错误等级不能为空")
        private String errorLevel;

        private BigDecimal deductPoints;
        private String handleMethod;
        private Long recorderId;
        private String recorderName;
        private String impactAssessment;
        private Integer sortOrder;
        private Integer visibleOnScreen;
    }
}
