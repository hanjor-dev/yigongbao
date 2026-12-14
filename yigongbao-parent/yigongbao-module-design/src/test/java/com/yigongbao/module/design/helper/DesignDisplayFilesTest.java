package com.yigongbao.module.design.helper;

import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.basic.file.service.FileService;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.*;

class DesignDisplayFilesTest {
    @Test
    void documentsResolveTheirRegisteredUrlEvenWhenTheStoredIdIsMissingOrObsolete() {
        var files = mock(FileService.class);
        var order = new OrderMainEntity();
        order.setOrderCode("202604150001");
        order.setPublicOrderCode("PUBLIC");
        String original = "https://storage/202604150001/drawing.xlsx";
        var registered = new com.yigongbao.module.basic.file.vo.FileVO();
        registered.setId("current");
        registered.setFileName("202604150001-drawing.xlsx");
        when(files.getMetadataByUrl(original)).thenReturn(registered);
        when(files.createDisplayPreviewUrl("current", original, "PUBLIC-drawing.xlsx", false)).thenReturn("/preview/token");
        when(files.createDisplayUrl("current", original, "PUBLIC-drawing.xlsx")).thenReturn("/download/token");
        for (String storedId : new String[]{null, "obsolete"}) {
            var document = DesignDisplayFiles.document(files, order, original, storedId);
            assertEquals("current", document.fileId());
            assertEquals("/preview/token", document.previewUrl());
            assertEquals("/download/token", document.downloadUrl());
        }

        String unregistered = original + ".missing";
        var missing = DesignDisplayFiles.document(files, order, unregistered, "another-file");
        assertNull(missing.fileId());
        assertNull(missing.previewUrl());
        assertNull(missing.downloadUrl());
        verify(files, never()).getById(any());
        verify(files, never()).createDisplayPreviewUrl(any(), eq(unregistered), any(), anyBoolean());
    }

    @Test
    void signedClassicCaseDownloadResolvesMovedObjectByStoredUrl() {
        var files = mock(FileService.class);
        var order = new OrderMainEntity();
        order.setOrderCode("202604150001");
        String original = "https://storage/classic-cases/202604150001/bone.stl";
        when(files.createDisplayUrl("obsolete", original, "bone.stl")).thenReturn("/files/public/order-display/token");
        assertEquals("/files/public/order-display/token", DesignDisplayFiles.downloadUrl(files, order, original,
                original + "?signature=value", "obsolete", "bone.stl"));
    }
}
