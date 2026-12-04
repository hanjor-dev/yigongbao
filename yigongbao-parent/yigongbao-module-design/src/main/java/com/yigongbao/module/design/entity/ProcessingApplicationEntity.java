package com.yigongbao.module.design.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 包级加工申请。 */
@Data
@TableName("design_processing_application")
@EqualsAndHashCode(callSuper = false)
public class ProcessingApplicationEntity extends BaseEntity {
    private Long orderId;
    private Long packageId;
    private Integer revision;
    private String status;
    private LocalDateTime deliveryTime;
    private String processingRequirements;
    private String postalAddress;
    private String headerSnapshot;
    private Long archivedDocumentId;
    private LocalDateTime archivedAt;
}
