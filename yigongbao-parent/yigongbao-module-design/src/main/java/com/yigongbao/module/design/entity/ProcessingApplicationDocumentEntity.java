package com.yigongbao.module.design.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 加工申请文档版本。 */
@Data
@TableName("design_processing_application_document")
@EqualsAndHashCode(callSuper = false)
public class ProcessingApplicationDocumentEntity extends BaseEntity {
    private Long applicationId;
    private Integer revision;
    private String fileId;
    private String source;
    private String operatorName;
    private String templateVersion;
    private LocalDateTime generatedAt;
    private LocalDateTime confirmedAt;
}
