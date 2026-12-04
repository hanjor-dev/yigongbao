package com.yigongbao.module.backup.restore.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 持久化的线上恢复会话。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("order_restore_session")
public class RestoreSessionEntity extends BaseEntity {
    private Long orderId;
    private String restoreSessionId;
    private String idempotencyKey;
    private String requestDigest;
    private String manifestRevision;
    private String manifestSha256;
    private String conflictPolicy;
    private String relationSetHash;
    private Integer manifestSchemaVersion;
    private String backupCompleteness;
    private String relationshipStateHash;
    private String sessionStatus;
    private Integer version;
}
