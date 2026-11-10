package com.yigongbao.module.backup.receipt;

import com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptEntity;
import com.yigongbao.module.backup.receipt.mapper.OrderBackupReceiptMapper;
import com.yigongbao.module.backup.receipt.model.ReceiptCommand;
import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.manifest.model.BackupCompleteness;
import com.yigongbao.module.backup.manifest.OrderManifestService;
import com.yigongbao.module.backup.manifest.model.OrderManifest;
import com.yigongbao.module.backup.manifest.model.RelationGap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ReceiptServiceImplTest {
    @Test
    void logsReadableReceiptBusinessSummary() {
        Logger logger = (Logger) LoggerFactory.getLogger(ReceiptServiceImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start(); logger.addAppender(appender);
        try { service.put(command); } finally { logger.detachAppender(appender); }

        String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .collect(java.util.stream.Collectors.joining("\n"));
        assertThat(logs).contains("线上备份回执接收", "订单ID=1", "文件数量=1", "源文件容量=10 字节",
                "线上备份回执保存完成", "ACTIVE（有效）");
    }

    private final OrderBackupReceiptMapper mapper = mock(OrderBackupReceiptMapper.class);
    private final com.yigongbao.module.backup.receipt.mapper.OrderBackupReceiptObjectMapper objectMapper =
            mock(com.yigongbao.module.backup.receipt.mapper.OrderBackupReceiptObjectMapper.class);
    private final OrderManifestService manifests = mock(OrderManifestService.class);
    private final ReceiptServiceImpl service = new ReceiptServiceImpl(mapper, objectMapper, manifests);
    private final ReceiptCommand.ReceiptObject object = new ReceiptCommand.ReceiptObject(
            "asset-1", 1L, "drawing", "COS", "", "orders/1/a.pdf", "*", 10L, "c".repeat(64));
    private final ReceiptCommand command = new ReceiptCommand(1L, "a".repeat(64), "a".repeat(64),
            "b".repeat(64), 1, 10L, "idem-1", 1, BackupCompleteness.COMPLETE,
            0, "d".repeat(64), "e".repeat(64), LocalDateTime.now(), java.util.List.of(object));

    @BeforeEach
    void stubCurrentManifestState() {
        when(mapper.lockOrderForUpdate(1L)).thenReturn(1L);
        when(manifests.createRelationshipStateForUpdate(1L)).thenReturn(currentManifest(
                "a".repeat(64), BackupCompleteness.COMPLETE, 0, "d".repeat(64), "e".repeat(64)));
    }

    @Test
    void locksOrderRowBeforeRebuildingManifestEvidence() {
        service.put(command);

        org.mockito.InOrder order = inOrder(mapper, manifests);
        order.verify(mapper).lockOrderForUpdate(1L);
        order.verify(manifests).createRelationshipStateForUpdate(1L);
    }

    @Test
    void rejectsReceiptWhenManifestChangedAfterConfirmation() {
        when(manifests.createRelationshipStateForUpdate(1L)).thenReturn(currentManifest(
                "f".repeat(64), BackupCompleteness.COMPLETE, 0, "d".repeat(64), "e".repeat(64)));

        assertThatThrownBy(() -> service.put(command))
                .isInstanceOf(ReceiptConflictException.class)
                .extracting(error -> ((ReceiptConflictException) error).errorCode())
                .isEqualTo(BackupErrorCode.MANIFEST_CHANGED);
        verify(mapper, never()).insert(any(OrderBackupReceiptEntity.class));
    }

    @Test
    void rejectsReceiptWhenRelationshipStateChangedAfterConfirmation() {
        when(manifests.createRelationshipStateForUpdate(1L)).thenReturn(currentManifest(
                "a".repeat(64), BackupCompleteness.COMPLETE, 0, "d".repeat(64), "f".repeat(64)));

        assertThatThrownBy(() -> service.put(command))
                .isInstanceOf(ReceiptConflictException.class)
                .extracting(error -> ((ReceiptConflictException) error).errorCode())
                .isEqualTo(BackupErrorCode.MANIFEST_CHANGED);
        verify(mapper, never()).insert(any(OrderBackupReceiptEntity.class));
    }

    @Test
    void acceptsDegradedReceiptWhenCurrentGapEvidenceStillMatches() {
        ReceiptCommand degraded = new ReceiptCommand(1L, "a".repeat(64), "a".repeat(64),
                "b".repeat(64), 1, 10L, "idem-degraded", 1, BackupCompleteness.INCOMPLETE,
                1, "f".repeat(64), "9".repeat(64), command.backupCompletedAt(), command.objects());
        when(manifests.createRelationshipStateForUpdate(1L)).thenReturn(currentManifest(
                "a".repeat(64), BackupCompleteness.INCOMPLETE, 1, "f".repeat(64), "9".repeat(64)));

        assertThat(service.put(degraded).getBackupCompleteness()).isEqualTo("INCOMPLETE");
        verify(mapper).insert(any(OrderBackupReceiptEntity.class));
    }

    @Test
    void sameIdempotencyAndDigestReturnsExistingReceipt() {
        OrderBackupReceiptEntity existing = matchingExisting(command);
        existing.setId(10L);
        existing.setReceiptVersion(2);
        when(mapper.selectByIdempotencyKey("idem-1")).thenReturn(existing);
        when(objectMapper.selectList(any())).thenReturn(java.util.List.of(storedObject(10L, object)));

        assertThat(service.put(command)).isSameAs(existing);
        verify(mapper, never()).insert(any(OrderBackupReceiptEntity.class));
    }

    @Test
    void idempotencyDigestConflictIsRejected() {
        OrderBackupReceiptEntity existing = new OrderBackupReceiptEntity();
        existing.setManifestSha256("c".repeat(64));
        existing.setPackageSha256(command.packageSha256());
        when(mapper.selectByIdempotencyKey("idem-1")).thenReturn(existing);

        assertThatThrownBy(() -> service.put(command))
                .isInstanceOf(ReceiptConflictException.class)
                .extracting(error -> ((ReceiptConflictException) error).errorCode())
                .isEqualTo(BackupErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void stateCasConflictIsRejected() {
        when(mapper.updateStatusCas(3L, 1, "SUSPENDED")).thenReturn(0);

        assertThatThrownBy(() -> service.changeStatus(3L, 1, "SUSPENDED"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void inactiveHistoricalReceiptDoesNotBlockNewTerminalReceipt() {
        OrderBackupReceiptEntity previous = new OrderBackupReceiptEntity();
        previous.setId(8L);
        previous.setReceiptVersion(1);
        previous.setReceiptStatus("SUSPENDED");
        when(mapper.selectCurrent(1L)).thenReturn(previous);
        when(mapper.selectLatestForUpdate(1L)).thenReturn(previous);

        ReceiptCommand next = new ReceiptCommand(command.orderId(), command.manifestRevision(),
                command.manifestSha256(), command.packageSha256(), command.fileCount(),
                command.sourceTotalSize(), "idem-2", 1, command.backupCompleteness(),
                command.relationGapCount(), command.relationGapHash(), command.relationshipStateHash(),
                command.backupCompletedAt(), command.objects());
        service.put(next);

        verify(mapper).clearCurrent(1L);
        org.mockito.ArgumentCaptor<OrderBackupReceiptEntity> inserted =
                org.mockito.ArgumentCaptor.forClass(OrderBackupReceiptEntity.class);
        verify(mapper).insert(inserted.capture());
        assertThat(inserted.getValue().getReceiptVersion()).isEqualTo(2);
    }

    @Test
    void activeReceiptIsTerminalEvenWhenNewReceiptVersionIsHigher() {
        OrderBackupReceiptEntity previous = new OrderBackupReceiptEntity();
        previous.setReceiptVersion(1);
        previous.setReceiptStatus("ACTIVE");
        when(mapper.selectCurrent(1L)).thenReturn(previous);

        ReceiptCommand next = new ReceiptCommand(command.orderId(), command.manifestRevision(),
                command.manifestSha256(), command.packageSha256(), command.fileCount(),
                command.sourceTotalSize(), "idem-2", 2, BackupCompleteness.INCOMPLETE,
                1, "f".repeat(64), "9".repeat(64), command.backupCompletedAt(), command.objects());
        assertThatThrownBy(() -> service.put(next))
                .isInstanceOf(ReceiptConflictException.class)
                .extracting(error -> ((ReceiptConflictException) error).errorCode())
                .isEqualTo(BackupErrorCode.STATE_CONFLICT);
        verify(mapper, never()).clearCurrent(1L);
        verify(mapper, never()).insert(any(OrderBackupReceiptEntity.class));
    }

    @Test
    void idempotencyKeyCannotReturnReceiptOwnedByAnotherOrder() {
        OrderBackupReceiptEntity existing = matchingExisting(command);
        existing.setOrderId(99L);
        when(mapper.selectByIdempotencyKey("idem-1")).thenReturn(existing);

        assertThatThrownBy(() -> service.put(command))
                .isInstanceOf(ReceiptConflictException.class)
                .extracting(error -> ((ReceiptConflictException) error).errorCode())
                .isEqualTo(BackupErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void differentCompletenessUnderSameIdempotencyKeyIsRejected() {
        OrderBackupReceiptEntity existing = new OrderBackupReceiptEntity();
        existing.setManifestSha256(command.manifestSha256());
        existing.setPackageSha256(command.packageSha256());
        existing.setBackupCompleteness("COMPLETE");
        existing.setRelationGapCount(0);
        existing.setRelationGapHash(command.relationGapHash());
        existing.setRelationshipStateHash(command.relationshipStateHash());
        existing.setBackupCompleteness("INCOMPLETE");
        existing.setRelationGapCount(1);
        existing.setRelationGapHash("f".repeat(64));
        existing.setRelationshipStateHash("9".repeat(64));
        when(mapper.selectByIdempotencyKey("idem-1")).thenReturn(existing);

        assertThatThrownBy(() -> service.put(command))
                .isInstanceOf(ReceiptConflictException.class)
                .extracting(error -> ((ReceiptConflictException) error).errorCode())
                .isEqualTo(BackupErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void uniqueConstraintRaceWithDifferentIdempotencyKeyBecomesStateConflict() {
        OrderBackupReceiptEntity winner = new OrderBackupReceiptEntity();
        winner.setReceiptStatus("ACTIVE");
        when(mapper.selectCurrent(1L)).thenReturn(null, winner);
        when(mapper.insert(any(OrderBackupReceiptEntity.class)))
                .thenThrow(new DuplicateKeyException("current order winner"));

        assertThatThrownBy(() -> service.put(command))
                .isInstanceOf(ReceiptConflictException.class)
                .extracting(error -> ((ReceiptConflictException) error).errorCode())
                .isEqualTo(BackupErrorCode.STATE_CONFLICT);
    }

    @Test
    void persistsCompletenessAndRelationshipStateEvidence() {
        service.put(command);

        org.mockito.ArgumentCaptor<OrderBackupReceiptEntity> captor =
                org.mockito.ArgumentCaptor.forClass(OrderBackupReceiptEntity.class);
        verify(mapper).insert(captor.capture());
        assertThat(captor.getValue().getBackupCompleteness()).isEqualTo("COMPLETE");
        assertThat(captor.getValue().getRelationGapCount()).isZero();
        assertThat(captor.getValue().getRelationGapHash()).isEqualTo("d".repeat(64));
        assertThat(captor.getValue().getRelationshipStateHash()).isEqualTo("e".repeat(64));
    }

    private static OrderBackupReceiptEntity matchingExisting(ReceiptCommand command) {
        OrderBackupReceiptEntity existing = new OrderBackupReceiptEntity();
        existing.setOrderId(command.orderId());
        existing.setManifestRevision(command.manifestRevision());
        existing.setManifestSha256(command.manifestSha256());
        existing.setPackageSha256(command.packageSha256());
        existing.setFileCount(command.fileCount());
        existing.setSourceTotalSize(command.sourceTotalSize());
        existing.setReceiptVersion(command.receiptVersion());
        existing.setBackupCompletedAt(command.backupCompletedAt());
        existing.setBackupCompleteness(command.backupCompleteness().name());
        existing.setRelationGapCount(command.relationGapCount());
        existing.setRelationGapHash(command.relationGapHash());
        existing.setRelationshipStateHash(command.relationshipStateHash());
        return existing;
    }

    private static com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptObjectEntity storedObject(
            Long receiptId, ReceiptCommand.ReceiptObject item) {
        var row = new com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptObjectEntity();
        row.setReceiptId(receiptId); row.setAssetIdentity(item.assetIdentity()); row.setFileId(item.fileId());
        row.setAssetType(item.assetType()); row.setPlatform(item.platform()); row.setBucket(item.bucket());
        row.setObjectKey(item.objectKey()); row.setVersionIdentity(item.versionIdentity());
        row.setSizeBytes(item.sizeBytes()); row.setSha256(item.sha256());
        return row;
    }

    private static OrderManifest currentManifest(String revision, BackupCompleteness completeness,
                                                 int gapCount, String gapHash, String relationshipHash) {
        java.util.List<RelationGap> gaps = gapCount == 0 ? java.util.List.of() : java.util.List.of(
                new RelationGap("ORDER_FILE", "1", "owner", "missing", "2",
                        "FILE_RECORD_NOT_FOUND", "文件记录不存在", "7".repeat(64)));
        return new OrderManifest(2, 1L, revision, java.time.Instant.now(), java.util.Map.of(),
                java.util.Map.of(), java.util.List.of(), "{}", "identity", completeness,
                gaps, gapCount, gapHash, relationshipHash);
    }
}
