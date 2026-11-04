package com.yigongbao.module.backup.receipt;

import com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptEntity;
import com.yigongbao.module.backup.receipt.mapper.OrderBackupReceiptMapper;
import com.yigongbao.module.backup.receipt.model.ReceiptCommand;
import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import org.junit.jupiter.api.Test;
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
    private final ReceiptServiceImpl service = new ReceiptServiceImpl(mapper, objectMapper);
    private final ReceiptCommand.ReceiptObject object = new ReceiptCommand.ReceiptObject(
            "asset-1", 1L, "drawing", "COS", "", "orders/1/a.pdf", "*", 10L, "c".repeat(64));
    private final ReceiptCommand command = new ReceiptCommand(1L, "rev-1", "a".repeat(64),
            "b".repeat(64), 1, 10L, "idem-1", 1, LocalDateTime.now(), java.util.List.of(object));

    @Test
    void sameIdempotencyAndDigestReturnsExistingReceipt() {
        OrderBackupReceiptEntity existing = new OrderBackupReceiptEntity();
        existing.setManifestSha256(command.manifestSha256());
        existing.setPackageSha256(command.packageSha256());
        when(mapper.selectByIdempotencyKey("idem-1")).thenReturn(existing);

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
    void newReceiptClosesPreviousCurrentReceiptBeforeInsert() {
        OrderBackupReceiptEntity previous = new OrderBackupReceiptEntity();
        previous.setId(8L);
        previous.setReceiptVersion(1);
        when(mapper.selectCurrent(1L)).thenReturn(previous);

        ReceiptCommand next = new ReceiptCommand(command.orderId(), command.manifestRevision(),
                command.manifestSha256(), command.packageSha256(), command.fileCount(),
                command.sourceTotalSize(), "idem-2", 2, command.backupCompletedAt(), command.objects());
        service.put(next);

        verify(mapper).clearCurrent(1L);
        verify(mapper).insert(any(OrderBackupReceiptEntity.class));
    }

    @Test
    void receiptVersionMustIncreaseBeyondCurrentVersion() {
        OrderBackupReceiptEntity previous = new OrderBackupReceiptEntity();
        previous.setReceiptVersion(1);
        when(mapper.selectCurrent(1L)).thenReturn(previous);

        assertThatThrownBy(() -> service.put(command))
                .isInstanceOf(ReceiptConflictException.class)
                .hasMessageContaining("版本");
        verify(mapper, never()).clearCurrent(1L);
        verify(mapper, never()).insert(any(OrderBackupReceiptEntity.class));
    }
}
