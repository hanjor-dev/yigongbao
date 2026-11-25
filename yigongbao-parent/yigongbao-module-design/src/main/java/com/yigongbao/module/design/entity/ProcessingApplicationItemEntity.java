package com.yigongbao.module.design.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 加工申请模型明细。 */
@Data
@TableName("design_processing_application_item")
@EqualsAndHashCode(callSuper = false)
public class ProcessingApplicationItemEntity extends BaseEntity {
    private Long applicationId;
    private Integer sortOrder;
    private Long packageFileId;
    private String fileName;
    private String materialCode;
    private String materialName;
    private Integer quantity;
    private String remark;
}
