package com.yigongbao.module.backup.restore.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 恢复提交幂等证据。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("order_restore_commit")
public class RestoreCommitEntity extends BaseEntity {
    private String idempotencyKey;
    private String restoreSessionId;
    private Long orderId;
    private String requestDigest;
    private String signedPlanDigest;
    private String commitStatus;
    private String resultJson;
    private String idMappingDigest;
    private LocalDateTime committedAt;
}
