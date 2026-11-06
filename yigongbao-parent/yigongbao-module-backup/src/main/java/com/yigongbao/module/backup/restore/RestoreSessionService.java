package com.yigongbao.module.backup.restore;

import java.util.List;
import java.util.Map;

/**
 * 线上恢复会话服务。
 *
 * <p>prepare 固化不可变计划并返回 COS 直传目标；commit 仅接收该计划内所有对象的
 * 上传证据。恢复不删除任何 COS 对象，文件关系在提交事务中保留原文件 ID。</p>
 */
public interface RestoreSessionService {
    RestoreSession prepare(Long orderId, PrepareCommand command, String idempotencyKey);
    RestoreSession get(String sessionId);
    RestoreSession commit(String sessionId, CommitCommand command, String idempotencyKey);
    RestoreSession abort(String sessionId, String reason);

    record RestoreAsset(String assetIdentity, String originalFilename, long size, String sha256,
                        String platform, String sourceObjectKey, List<Map<String, Object>> relations) {}
    record PrepareCommand(String manifestRevision, String manifestSha256, String conflictPolicy,
                          String requestDigest, String assetSetDigest, String relationSetHash,
                          List<RestoreAsset> assets) {
        public PrepareCommand(String manifestRevision, String manifestSha256, String conflictPolicy,
                              String requestDigest, String assetSetDigest, String relationSetHash) {
            this(manifestRevision, manifestSha256, conflictPolicy, requestDigest, assetSetDigest, relationSetHash, List.of());
        }
    }
    record CommitCommand(String signedPlanDigest, List<UploadedAsset> uploads) {}
    record UploadedAsset(String assetIdentity, String objectKey, String versionId, String etag,
                         long size, String sha256) {}
    record RestoreSession(String id, Long orderId, String status, String manifestRevision,
                          String manifestSha256, String relationSetHash, String signedPlanDigest,
                          Map<String, String> uploadTargets, Map<String, String> uploadObjectKeys,
                          List<UploadedAsset> uploaded,
                          String failureReason) {
        /** 保持内部单元测试及旧调用方的二进制/源码兼容；旧协议不含显式对象键。 */
        public RestoreSession(String id, Long orderId, String status, String manifestRevision,
                              String manifestSha256, String relationSetHash, String signedPlanDigest,
                              Map<String, String> uploadTargets, List<UploadedAsset> uploaded,
                              String failureReason) {
            this(id, orderId, status, manifestRevision, manifestSha256, relationSetHash, signedPlanDigest,
                    uploadTargets, Map.of(), uploaded, failureReason);
        }
    }
}
