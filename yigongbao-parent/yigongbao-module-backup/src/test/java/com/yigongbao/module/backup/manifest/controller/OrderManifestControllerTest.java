package com.yigongbao.module.backup.manifest.controller;

import com.yigongbao.module.backup.manifest.OrderManifestService;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.OrderManifest;
import com.yigongbao.module.basic.file.entity.FileDetail;
import com.yigongbao.module.basic.file.mapper.FileDetailMapper;
import com.yigongbao.module.basic.file.service.FileDownloadUrlService;
import com.yigongbao.module.basic.file.service.impl.FileRecorderService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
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
        when(files.selectById("file-1")).thenReturn(detail);
        when(urls.generate(any(), eq("检查.dcm"))).thenReturn("https://cos.example/a?signature=short-lived");
        when(service.createManifest(1L)).thenReturn(new OrderManifest(1L, 1L, "rev", java.time.Instant.now(), Map.of(),
                List.of(new ManifestAsset("file-1", "file", "orders/a.dcm", "检查.dcm", null, 3L, List.of())), "{}", "sha"));

        var response = new OrderManifestController(service, files, recorder, urls).get(1L).getBody();

        assertThat(response.data().assets().getFirst().sourceObject().url())
                .isEqualTo("https://cos.example/a?signature=short-lived");
    }
}
