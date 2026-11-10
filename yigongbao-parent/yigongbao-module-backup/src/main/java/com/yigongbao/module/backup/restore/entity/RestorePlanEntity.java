package com.yigongbao.module.backup.restore.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.yigongbao.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 已签名且不可变的恢复对象计划。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("order_restore_plan")
public class RestorePlanEntity extends BaseEntity {
    private Long sessionId;
    private String signedPlanDigest;
    private String relationSetHash;
    private String relationshipStateHash;
    private String relationGapsJson;
    private String orderVersionToken;
    private String versionTokensJson;
    private String uploadTargetsJson;
    private String planStatus;
}
