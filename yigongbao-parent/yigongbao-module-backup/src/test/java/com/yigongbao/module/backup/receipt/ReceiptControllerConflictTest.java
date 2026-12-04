package com.yigongbao.module.backup.receipt;

import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.manifest.model.BackupCompleteness;
import com.yigongbao.module.backup.receipt.controller.ReceiptController;
import com.yigongbao.module.backup.receipt.model.ReceiptCommand;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

/** 回执状态冲突属于可识别业务冲突，不得伪装成 HTTP 500。 */
class ReceiptControllerConflictTest {
    @Test
    void mapsBackupCompletenessEvidenceIntoReceiptCommand() {
        ReceiptService service = mock(ReceiptService.class);
        when(service.put(any())).thenReturn(new com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptEntity());
        ReceiptController controller = new ReceiptController(service);
        var request = new ReceiptController.ReceiptPutRequest(
                "revision", "a".repeat(64), "b".repeat(64), 0, 0,
                BackupCompleteness.INCOMPLETE, 2, "c".repeat(64), "d".repeat(64),
                OffsetDateTime.parse("2026-11-10T09:00:00+08:00"), List.of());

        controller.put(7L, "idem-7", request);

        var captor = org.mockito.ArgumentCaptor.forClass(ReceiptCommand.class);
        verify(service).put(captor.capture());
        assertThat(captor.getValue().backupCompleteness()).isEqualTo(BackupCompleteness.INCOMPLETE);
        assertThat(captor.getValue().relationGapCount()).isEqualTo(2);
        assertThat(captor.getValue().relationGapHash()).isEqualTo("c".repeat(64));
        assertThat(captor.getValue().relationshipStateHash()).isEqualTo("d".repeat(64));
    }

    @Test
    void oldV1RequestDefaultsToCompleteWithoutInventingRelationshipHashes() {
        ReceiptService service = mock(ReceiptService.class);
        when(service.put(any())).thenReturn(new com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptEntity());
        ReceiptController controller = new ReceiptController(service);
        var request = new ReceiptController.ReceiptPutRequest(
                "revision", "a".repeat(64), "b".repeat(64), 0, 0,
                null, 0, null, null,
                OffsetDateTime.parse("2026-11-10T09:00:00+08:00"), List.of());

        controller.put(7L, "legacy-v1", request);

        var captor = org.mockito.ArgumentCaptor.forClass(ReceiptCommand.class);
        verify(service).put(captor.capture());
        assertThat(captor.getValue().backupCompleteness()).isEqualTo(BackupCompleteness.COMPLETE);
        assertThat(captor.getValue().relationGapCount()).isZero();
        assertThat(captor.getValue().relationshipStateHash()).isNull();
    }

    @Test
    void mapsReceiptVersionConflictToStableHttp409Response() {
        ReceiptController controller = new ReceiptController(mock(ReceiptService.class));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("backup.security.requestId", "req-42");

        var response = controller.handleConflict(
                new ReceiptConflictException(BackupErrorCode.STATE_CONFLICT, "凭证版本必须大于当前凭证版本"),
                request);

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("STATE_CONFLICT");
        assertThat(response.getBody().requestId()).isEqualTo("req-42");
    }
}
