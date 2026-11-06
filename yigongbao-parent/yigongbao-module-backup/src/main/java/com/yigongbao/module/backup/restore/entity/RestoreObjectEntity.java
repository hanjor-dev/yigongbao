package com.yigongbao.module.backup.restore.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 单一恢复对象的计划和上传证据。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("order_restore_object")
public class RestoreObjectEntity extends BaseEntity {
    private Long sessionId;
    private String assetIdentity;
    private Long originalFileId;
    private String targetObjectKey;
    private String versionId;
    private String etag;
    private Long sizeBytes;
    private String sha256;
    private String evidenceDigest;
    private String objectStatus;
}
