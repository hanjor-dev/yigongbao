package com.yigongbao.module.backup.receipt.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 订单备份凭证对应的 COS 对象级证据，不保存短时效预签名地址。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("order_backup_receipt_object")
public class OrderBackupReceiptObjectEntity extends BaseEntity {
    private Long receiptId;
    private String assetIdentity;
    private Long fileId;
    private String assetType;
    private String platform;
    private String bucket;
    private String objectKey;
    private String sourceUrl;
    private Long sizeBytes;
    private String etag;
    private String versionIdentity;
    private String sha256;
}
