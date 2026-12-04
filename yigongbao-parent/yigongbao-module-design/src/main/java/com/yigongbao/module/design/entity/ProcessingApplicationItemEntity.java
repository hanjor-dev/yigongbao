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
    private String groupKey;
    private String productCategory;
    private String productCategoryName;
    private Long productId;
    private String productName;
    private Long specId;
    private String specName;
    private String colorCode;
    private String colorName;
    private Long applicationId;
    private Integer sortOrder;
    private Long packageFileId;
    private String fileName;
    private String materialCode;
    private String materialName;
    private Integer quantity;
    private String remark;
}
