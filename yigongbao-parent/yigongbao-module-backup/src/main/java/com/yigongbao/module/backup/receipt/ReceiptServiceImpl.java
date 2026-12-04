package com.yigongbao.module.backup.receipt;

import com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptEntity;
import com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptObjectEntity;
import com.yigongbao.module.backup.receipt.mapper.OrderBackupReceiptMapper;
import com.yigongbao.module.backup.receipt.mapper.OrderBackupReceiptObjectMapper;
import com.yigongbao.module.backup.receipt.model.ReceiptCommand;
import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.manifest.model.BackupCompleteness;
import com.yigongbao.module.backup.manifest.OrderManifestService;
import com.yigongbao.module.backup.manifest.model.OrderManifest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.yigongbao.module.backup.common.BackupLogFormatter;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

/** 凭证版本、当前唯一性和状态 CAS 服务。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReceiptServiceImpl implements ReceiptService {
    private final OrderBackupReceiptMapper mapper;
    private final OrderBackupReceiptObjectMapper objectMapper;
    private final OrderManifestService manifestService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderBackupReceiptEntity put(ReceiptCommand command) {
        validate(command);
        long startedAt = System.nanoTime();
        log.info("线上备份回执接收｜订单ID={}｜凭证版本={}｜文件数量={}｜源文件容量={}｜清单版本={}｜包摘要={}",
                command.orderId(), command.receiptVersion(), command.fileCount(),
                BackupLogFormatter.bytes(command.sourceTotalSize()),
                BackupLogFormatter.shortHash(command.manifestRevision()),
                BackupLogFormatter.shortHash(command.packageSha256()));
        OrderBackupReceiptEntity existing = mapper.selectByIdempotencyKey(command.idempotencyKey());
        if (existing != null) {
            if (!sameEvidence(existing, command)) {
                log.warn("线上备份回执拒绝｜订单ID={}｜原因=幂等键对应的摘要不一致｜已有凭证ID={}｜请求包摘要={}｜已有包摘要={}",
                        command.orderId(), existing.getId(), BackupLogFormatter.shortHash(command.packageSha256()),
                        BackupLogFormatter.shortHash(existing.getPackageSha256()));
                throw new ReceiptConflictException(BackupErrorCode.IDEMPOTENCY_KEY_REUSED,
                        "幂等键已用于不同凭证摘要");
            }
            log.info("线上备份回执幂等命中｜订单ID={}｜凭证ID={}｜状态={}", command.orderId(),
                    existing.getId(), BackupLogFormatter.status(existing.getReceiptStatus()));
            return existing;
        }
        OrderBackupReceiptEntity latest = mapper.selectLatestForUpdate(command.orderId());
        OrderBackupReceiptEntity previous = mapper.selectCurrent(command.orderId());
        if (previous != null && "ACTIVE".equals(previous.getReceiptStatus())) {
            log.warn("线上备份回执拒绝｜订单ID={}｜原因=订单已有活动终态凭证｜当前凭证ID={}",
                    command.orderId(), previous.getId());
            throw new ReceiptConflictException(BackupErrorCode.STATE_CONFLICT,
                    "订单已有有效完整或降级备份凭证");
        }
        if (mapper.lockOrderForUpdate(command.orderId()) == null) {
            throw new ReceiptConflictException(BackupErrorCode.MANIFEST_CHANGED,
                    "订单不存在或已删除");
        }
        verifyCurrentManifestEvidence(command);
        // 非 ACTIVE 历史记录不阻止形成新的唯一终态。
        if (previous != null) {
            mapper.clearCurrent(command.orderId());
        }
        OrderBackupReceiptEntity entity = new OrderBackupReceiptEntity();
        entity.setOrderId(command.orderId());
        entity.setManifestRevision(command.manifestRevision());
        entity.setManifestSha256(command.manifestSha256());
        entity.setPackageSha256(command.packageSha256());
        entity.setFileCount(command.fileCount());
        entity.setSourceTotalSize(command.sourceTotalSize());
        entity.setLocalIdempotencyKey(command.idempotencyKey());
        entity.setReceiptVersion(latest == null ? 1 : latest.getReceiptVersion() + 1);
        entity.setBackupCompleteness(command.backupCompleteness().name());
        entity.setRelationGapCount(command.relationGapCount());
        entity.setRelationGapHash(command.relationGapHash());
        entity.setRelationshipStateHash(command.relationshipStateHash());
        entity.setPreviousReceiptId(previous == null ? null : previous.getId());
        entity.setIsCurrent(1);
        entity.setStateVersion(0);
        entity.setBackupCompletedAt(command.backupCompletedAt());
        entity.setReceiptStatus("ACTIVE");
        try {
            mapper.insert(entity);
            for (ReceiptCommand.ReceiptObject object : command.objects()) {
                OrderBackupReceiptObjectEntity detail = new OrderBackupReceiptObjectEntity();
                detail.setReceiptId(entity.getId());
                detail.setAssetIdentity(object.assetIdentity());
                detail.setFileId(object.fileId());
                detail.setAssetType(object.assetType());
                detail.setPlatform(object.platform());
                detail.setBucket(object.bucket());
                detail.setObjectKey(object.objectKey());
                detail.setVersionIdentity(object.versionIdentity());
                detail.setSizeBytes(object.sizeBytes());
                detail.setSha256(object.sha256());
                objectMapper.insert(detail);
            }
        } catch (DuplicateKeyException duplicate) {
            OrderBackupReceiptEntity raced = mapper.selectByIdempotencyKey(command.idempotencyKey());
            if (raced != null && sameEvidence(raced, command)) {
                return raced;
            }
            OrderBackupReceiptEntity winner = mapper.selectCurrent(command.orderId());
            if (winner != null && "ACTIVE".equals(winner.getReceiptStatus())) {
                throw new ReceiptConflictException(BackupErrorCode.STATE_CONFLICT,
                        "订单终态凭证已由并发任务创建");
            }
            throw duplicate;
        }
        log.info("线上备份回执保存完成｜订单ID={}｜凭证ID={}｜凭证版本={}｜文件数量={}｜状态={}｜执行耗时={}",
                command.orderId(), entity.getId(), entity.getReceiptVersion(), command.fileCount(),
                BackupLogFormatter.status(entity.getReceiptStatus()),
                BackupLogFormatter.duration((System.nanoTime() - startedAt) / 1_000_000L));
        return entity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changeStatus(Long receiptId, int expectedVersion, String status) {
        if (receiptId == null || status == null || !status.matches("ACTIVE|SUSPENDED|INVALIDATED")) {
            throw new IllegalArgumentException("凭证状态参数无效");
        }
        if (mapper.updateStatusCas(receiptId, expectedVersion, status) != 1) {
            throw new IllegalStateException("凭证状态版本冲突");
        }
    }

    private void validate(ReceiptCommand command) {
        if (command == null || command.orderId() == null || command.receiptVersion() < 1
                || command.manifestRevision() == null || command.manifestRevision().isBlank()
                || command.idempotencyKey() == null || command.idempotencyKey().isBlank()
                || command.fileCount() < 0 || command.sourceTotalSize() < 0
                || command.backupCompletedAt() == null
                || command.objects() == null || command.objects().size() != command.fileCount()
                || command.objects().stream().anyMatch(this::invalidObject)
                || command.backupCompleteness() == null
                || command.backupCompleteness() == BackupCompleteness.NOT_APPLICABLE
                || command.relationGapCount() < 0
                || (command.backupCompleteness() == BackupCompleteness.COMPLETE
                    && command.relationGapCount() != 0)
                || (command.backupCompleteness() == BackupCompleteness.INCOMPLETE
                    && command.relationGapCount() < 1)
                || !validRelationshipEvidence(command)
                || command.manifestSha256() == null || !command.manifestSha256().matches("[0-9a-f]{64}")
                || command.packageSha256() == null || !command.packageSha256().matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("凭证摘要参数无效");
        }
    }

    private boolean validRelationshipEvidence(ReceiptCommand command) {
        boolean bothAbsent = command.relationGapHash() == null && command.relationshipStateHash() == null;
        if (bothAbsent) {
            return command.backupCompleteness() == BackupCompleteness.COMPLETE;
        }
        return command.relationGapHash() != null && command.relationGapHash().matches("[0-9a-f]{64}")
                && command.relationshipStateHash() != null
                && command.relationshipStateHash().matches("[0-9a-f]{64}");
    }

    /** 在形成终态回执的同一事务内锁定并复核当前清单，拒绝确认后的订单或关系漂移。 */
    private void verifyCurrentManifestEvidence(ReceiptCommand command) {
        OrderManifest current = manifestService.createRelationshipStateForUpdate(command.orderId());
        boolean manifestMatches = current != null
                && Objects.equals(current.revision(), command.manifestRevision())
                && Objects.equals(current.revision(), command.manifestSha256());
        boolean hasRelationshipEvidence = command.relationGapHash() != null
                || command.relationshipStateHash() != null;
        boolean relationshipMatches = !hasRelationshipEvidence || current != null
                && current.backupCompleteness() == command.backupCompleteness()
                && current.relationGapCount() == command.relationGapCount()
                && Objects.equals(current.relationGapHash(), command.relationGapHash())
                && Objects.equals(current.relationshipStateHash(), command.relationshipStateHash());
        if (!manifestMatches || !relationshipMatches) {
            throw new ReceiptConflictException(BackupErrorCode.MANIFEST_CHANGED,
                    "订单清单或文件关系在回执写入前已发生变化");
        }
    }

    private boolean sameEvidence(OrderBackupReceiptEntity existing, ReceiptCommand command) {
        return Objects.equals(existing.getOrderId(), command.orderId())
                && Objects.equals(existing.getManifestRevision(), command.manifestRevision())
                && Objects.equals(existing.getManifestSha256(), command.manifestSha256())
                && Objects.equals(existing.getPackageSha256(), command.packageSha256())
                && Objects.equals(existing.getFileCount(), command.fileCount())
                && Objects.equals(existing.getSourceTotalSize(), command.sourceTotalSize())
                && sameTime(existing.getBackupCompletedAt(), command.backupCompletedAt())
                && Objects.equals(existing.getBackupCompleteness(), command.backupCompleteness().name())
                && Objects.equals(existing.getRelationGapCount(), command.relationGapCount())
                && Objects.equals(existing.getRelationGapHash(), command.relationGapHash())
                && Objects.equals(existing.getRelationshipStateHash(), command.relationshipStateHash())
                && sameObjects(existing.getId(), command.objects());
    }

    private boolean sameObjects(Long receiptId, List<ReceiptCommand.ReceiptObject> requested) {
        if (receiptId == null) return requested == null || requested.isEmpty();
        List<OrderBackupReceiptObjectEntity> stored = objectMapper.selectList(
                Wrappers.<OrderBackupReceiptObjectEntity>lambdaQuery()
                        .eq(OrderBackupReceiptObjectEntity::getReceiptId, receiptId)
                        .orderByAsc(OrderBackupReceiptObjectEntity::getAssetIdentity));
        List<ReceiptCommand.ReceiptObject> expected = requested == null ? List.of() : requested.stream()
                .sorted(Comparator.comparing(ReceiptCommand.ReceiptObject::assetIdentity)).toList();
        if (stored == null || stored.size() != expected.size()) return false;
        for (int i = 0; i < expected.size(); i++) {
            OrderBackupReceiptObjectEntity actual = stored.get(i);
            ReceiptCommand.ReceiptObject item = expected.get(i);
            if (!Objects.equals(actual.getAssetIdentity(), item.assetIdentity())
                    || !Objects.equals(actual.getFileId(), item.fileId())
                    || !Objects.equals(actual.getAssetType(), item.assetType())
                    || !Objects.equals(actual.getPlatform(), item.platform())
                    || !Objects.equals(actual.getBucket(), item.bucket())
                    || !Objects.equals(actual.getObjectKey(), item.objectKey())
                    || !Objects.equals(actual.getVersionIdentity(), item.versionIdentity())
                    || !Objects.equals(actual.getSizeBytes(), item.sizeBytes())
                    || !Objects.equals(actual.getSha256(), item.sha256())) return false;
        }
        return true;
    }

    private static boolean sameTime(java.time.LocalDateTime left, java.time.LocalDateTime right) {
        if (left == null || right == null) return left == right;
        return left.truncatedTo(ChronoUnit.MILLIS).equals(right.truncatedTo(ChronoUnit.MILLIS));
    }

    private boolean invalidObject(ReceiptCommand.ReceiptObject object) {
        return object == null || object.assetIdentity() == null || object.assetIdentity().isBlank()
                || object.assetType() == null || object.assetType().isBlank()
                || object.platform() == null || object.platform().isBlank()
                || object.bucket() == null || object.objectKey() == null || object.objectKey().isBlank()
                || object.versionIdentity() == null || object.versionIdentity().isBlank()
                || object.sizeBytes() < 0
                || object.sha256() == null || !object.sha256().matches("[0-9a-f]{64}");
    }
}
