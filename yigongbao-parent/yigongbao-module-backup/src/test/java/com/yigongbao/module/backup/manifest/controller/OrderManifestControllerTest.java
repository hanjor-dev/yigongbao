package com.yigongbao.module.backup.manifest.controller;

import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.manifest.ManifestResolutionException;
import com.yigongbao.module.backup.manifest.OrderManifestService;
import com.yigongbao.module.backup.manifest.model.BackupCompleteness;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.OrderManifest;
import com.yigongbao.module.backup.manifest.model.RelationGap;
import com.yigongbao.module.basic.file.entity.FileDetail;
import com.yigongbao.module.basic.file.mapper.FileDetailMapper;
import com.yigongbao.module.basic.file.service.FileDownloadUrlService;
import com.yigongbao.module.basic.file.service.impl.FileRecorderService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class OrderManifestControllerTest {
    @Test
    void returnsPresignedCosUrlInsteadOfStoredPublicUrl() {
        OrderManifestService service = mock(OrderManifestService.class);
        FileDetailMapper files = mock(FileDetailMapper.class);
        FileRecorderService recorder = mock(FileRecorderService.class);
        FileDownloadUrlService urls = mock(FileDownloadUrlService.class);
        FileDetail detail = new FileDetail();
        detail.setId("file-1");
        detail.setFilename("a.dcm");
        detail.setOriginalFilename("检查.dcm");
        when(files.selectBatchIds(anyCollection())).thenReturn(List.of(detail));
        when(urls.generate(any(), eq("检查.dcm"))).thenReturn("https://cos.example/a?signature=short-lived");
        when(service.createManifest(1L)).thenReturn(new OrderManifest(1L, 1L, "rev", java.time.Instant.now(), Map.of(),
                List.of(new ManifestAsset("file-1", "file", "orders/a.dcm", "检查.dcm", null, 3L, List.of())), "{}", "sha"));

        var response = new OrderManifestController(service, files, recorder, urls).get(1L).getBody();

        assertThat(response.data().assets().getFirst().sourceObject().url())
                .isEqualTo("https://cos.example/a?signature=short-lived");
        verify(files).selectBatchIds(anyCollection());
        verify(files, never()).selectById(any());
    }

    @Test
    void degradedEndpointReturnsV2CompletenessAndGapEvidenceEvenWithoutAssets() {
        OrderManifestService service = mock(OrderManifestService.class);
        RelationGap gap = new RelationGap("ORDER_FILE", "100", "owner", "10.1", "200",
                "FILE_RECORD_NOT_FOUND", "订单文件不存在", "relation");
        when(service.createDegradedManifest(1L)).thenReturn(new OrderManifest(
                2, 1, "rev", java.time.Instant.now(), Map.of(), Map.of(), List.of(), "{}", "resolved",
                BackupCompleteness.INCOMPLETE, List.of(gap), 1, "gap-hash", "state-hash"));
        OrderManifestController controller = new OrderManifestController(service, mock(FileDetailMapper.class),
                mock(FileRecorderService.class), mock(FileDownloadUrlService.class));

        var response = controller.getDegraded(1L).getBody().data();

        assertThat(response.manifestSchemaVersion()).isEqualTo(2);
        assertThat(response.backupCompleteness()).isEqualTo("INCOMPLETE");
        assertThat(response.assets()).isEmpty();
        assertThat(response.relationGaps()).containsExactly(gap);
        assertThat(response.relationGapCount()).isEqualTo(1);
        assertThat(response.relationshipStateHash()).isEqualTo("state-hash");
    }

    @Test
    void manifestBusinessErrorsKeepTheirSpecificStableCode() {
        OrderManifestController controller = new OrderManifestController(mock(OrderManifestService.class),
                mock(FileDetailMapper.class), mock(FileRecorderService.class), mock(FileDownloadUrlService.class));

        var strict = controller.relationBroken(new ManifestResolutionException("missing"));
        var repaired = controller.relationBroken(new ManifestResolutionException(
                BackupErrorCode.RELATION_GAPS_RESOLVED, "关系已修复"));
        var drift = controller.relationBroken(new ManifestResolutionException(
                BackupErrorCode.MANIFEST_CHANGED, "状态已变化"));

        assertThat(strict.getBody().code()).isEqualTo("RELATION_BROKEN");
        assertThat(repaired.getBody().code()).isEqualTo("RELATION_GAPS_RESOLVED");
        assertThat(repaired.getBody().retryable()).isFalse();
        assertThat(repaired.getStatusCode().value()).isEqualTo(409);
        assertThat(drift.getBody().code()).isEqualTo("MANIFEST_CHANGED");
        assertThat(drift.getStatusCode().value()).isEqualTo(412);
    }

    @Test
    void presignAuthorizationFailureFailsWholeRequestInsteadOfBecomingAGap() {
        OrderManifestService service = mock(OrderManifestService.class);
        FileDetailMapper files = mock(FileDetailMapper.class);
        FileDownloadUrlService urls = mock(FileDownloadUrlService.class);
        FileDetail detail = new FileDetail();
        detail.setId("201");
        detail.setFilename("a.dcm");
        when(files.selectBatchIds(anyCollection())).thenReturn(List.of(detail));
        when(service.createDegradedManifest(1L)).thenReturn(new OrderManifest(
                2, 1, "rev", java.time.Instant.now(), Map.of(), Map.of(),
                List.of(new ManifestAsset("201", "file", "orders/a.dcm", "a.dcm", null, 3, List.of())),
                "{}", "resolved", BackupCompleteness.INCOMPLETE,
                List.of(new RelationGap("ORDER_FILE", "100", "owner", null, null,
                        "FILE_ID_MISSING", "missing", "relation")), 1, "gap", "state"));
        when(urls.generate(any(), eq("a.dcm"))).thenThrow(new SecurityException("denied"));
        OrderManifestController controller = new OrderManifestController(
                service, files, mock(FileRecorderService.class), urls);

        assertThatThrownBy(() -> controller.getDegraded(1L))
                .isInstanceOf(SecurityException.class)
                .hasMessage("denied");
    }
}
