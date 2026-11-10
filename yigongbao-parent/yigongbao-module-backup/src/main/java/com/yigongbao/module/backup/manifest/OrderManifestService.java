package com.yigongbao.module.backup.manifest;

import com.yigongbao.module.backup.manifest.model.ManifestConfirmation;
import com.yigongbao.module.backup.manifest.model.OrderManifest;

/** 订单业务快照和完整文件清单服务。 */
public interface OrderManifestService {
    OrderManifest createManifest(Long orderId);

    OrderManifest createDegradedManifest(Long orderId);

    /** 恢复预检使用的当前 v2 关系状态；允许完整或带缺口，且不受备份终态凭证限制。 */
    OrderManifest createRelationshipState(Long orderId);
    OrderManifest createRelationshipStateForUpdate(Long orderId);

    ManifestConfirmation confirmManifest(Long orderId, String revision, String identityDigest);

    ManifestConfirmation confirmDegradedManifest(Long orderId, String revision, String relationshipStateHash);
}
