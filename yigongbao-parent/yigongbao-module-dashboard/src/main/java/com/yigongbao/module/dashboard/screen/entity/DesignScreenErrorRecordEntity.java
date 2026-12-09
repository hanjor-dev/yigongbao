package com.yigongbao.module.dashboard.screen.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 设计大屏-设计师出错信息记录实体
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("design_screen_error_record")
public class DesignScreenErrorRecordEntity extends BaseEntity {

    @TableId(type = IdType.AUTO)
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
}
