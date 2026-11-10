package com.yigongbao.module.backup.receipt.model;

import com.yigongbao.module.backup.manifest.model.BackupCompleteness;

import java.time.LocalDateTime;
import java.util.List;

/** 本地上传的订单凭证摘要；幂等键相同但摘要不同必须拒绝。 */
public record ReceiptCommand(Long orderId, String manifestRevision, String manifestSha256,
                             String packageSha256, int fileCount, long sourceTotalSize,
                             String idempotencyKey, int receiptVersion,
                             BackupCompleteness backupCompleteness, int relationGapCount,
                             String relationGapHash, String relationshipStateHash,
                             LocalDateTime backupCompletedAt, List<ReceiptObject> objects) {
    /** 历史 v1 严格凭证兼容构造器；没有证据时不得补造 v2 摘要。 */
    public ReceiptCommand(Long orderId, String manifestRevision, String manifestSha256,
                          String packageSha256, int fileCount, long sourceTotalSize,
                          String idempotencyKey, int receiptVersion,
                          LocalDateTime backupCompletedAt, List<ReceiptObject> objects) {
        this(orderId, manifestRevision, manifestSha256, packageSha256, fileCount, sourceTotalSize,
                idempotencyKey, receiptVersion, BackupCompleteness.COMPLETE, 0, null, null,
                backupCompletedAt, objects);
    }

    /** 单个已下载并校验通过的源对象证据。 */
    public record ReceiptObject(String assetIdentity, Long fileId, String assetType,
                                String platform, String bucket, String objectKey,
                                String versionIdentity, long sizeBytes, String sha256) { }
}
