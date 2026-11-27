package com.yigongbao.module.design.controller;

import com.yigongbao.module.design.service.DesignDocService;
import com.yigongbao.module.design.service.DesignQrImageService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DesignDocController.class)
class DesignDocControllerTest {

    @SpringBootApplication static class TestApplication {}
    @Autowired private MockMvc mockMvc;
    @MockBean private DesignDocService docService;
    @MockBean private DesignQrImageService qrImageService;

    @Test
    void qrImageQuery_delegatesOrderId() throws Exception {
        mockMvc.perform(get("/design/workorder/{orderId}/qr-image", 1L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        verify(qrImageService).getCurrent(1L);
    }

    @Test
    void qrImageUpload_delegatesMultipart() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "qr.png", "image/png", new byte[]{1});

        mockMvc.perform(multipart("/design/workorder/{orderId}/qr-image", 1L).file(file))
                .andExpect(status().isOk());

        verify(qrImageService).upload(eq(1L), any());
    }

    @Test
    void previewUrl_delegatesOrderAndPackageIds() throws Exception {
        mockMvc.perform(get("/design/workorder/{orderId}/package/{packageId}/drawing/preview-url", 1L, 2L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        verify(docService).getDrawingPreviewUrl(1L, 2L);
    }

    @Test
    void versions_delegatesIds() throws Exception {
        mockMvc.perform(get("/design/workorder/{orderId}/package/{packageId}/instruction/versions", 1L, 2L))
                .andExpect(status().isOk());
        verify(docService).listInstructionVersions(1L, 2L);
    }

    @Test
    void confirmDrawing_delegatesAllIds() throws Exception {
        mockMvc.perform(post("/design/workorder/{orderId}/package/{packageId}/drawing/confirm/{id}", 1L, 2L, 3L).param("expectedFileId", "v1"))
                .andExpect(status().isOk());
        verify(docService).confirmReviewedFile(1L, 2L, null, 3L, null, true, "v1");
    }

    @Test
    void uploadRevisedDrawing_requiresFile() throws Exception {
        mockMvc.perform(multipart("/design/workorder/{orderId}/package/{packageId}/drawing/upload-revised/{id}", 1L, 2L, 3L))
                .andExpect(status().isBadRequest());
    }

    @Test
    void saveScreenshot_delegatesPackageFileAndMultipart() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "screen.png", "image/png", new byte[]{1});
        mockMvc.perform(multipart("/design/workorder/{orderId}/package/{packageId}/files/{fileId}/screenshot", 1L, 2L, 3L)
                        .file(file))
                .andExpect(status().isOk());
        verify(docService).saveScreenshot(eq(1L), eq(2L), eq(null), eq(3L), any());
    }

    @Test
    void downloadInstruction_delegatesIds() throws Exception {
        mockMvc.perform(get("/design/workorder/1/package/2/instruction/download"))
                .andExpect(status().isOk());
        verify(docService).downloadInstruction(eq(1L), eq(2L), any());
    }

    @Test
    void uploadRevisedInstruction_delegatesMultipart() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "instruction.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1});
        mockMvc.perform(multipart("/design/workorder/1/package/2/instruction/upload-revised/3")
                        .file(file))
                .andExpect(status().isOk());
        verify(docService).uploadReviewedRevision(eq(1L), eq(2L), eq(null), eq(3L), eq(null), eq(false), eq(null), any());
    }

    @Test
    void confirmInstruction_delegatesAllIds() throws Exception {
        mockMvc.perform(post("/design/workorder/1/package/2/instruction/confirm/3").param("expectedFileId", "v1"))
                .andExpect(status().isOk());
        verify(docService).confirmReviewedFile(1L, 2L, null, 3L, null, false, "v1");
    }

    @Test
    void drawingDownloadAndPreview_delegateIds() throws Exception {
        mockMvc.perform(get("/design/workorder/1/package/2/drawing/download"))
                .andExpect(status().isOk());
        verify(docService).downloadDrawing(eq(1L), eq(2L), any());

        mockMvc.perform(get("/design/workorder/1/package/2/instruction/preview-url"))
                .andExpect(status().isOk());
        verify(docService).getInstructionPreviewUrl(1L, 2L);
    }

    @Test
    void drawingVersions_delegateIds() throws Exception {
        mockMvc.perform(get("/design/workorder/1/package/2/drawing/versions"))
                .andExpect(status().isOk());
        verify(docService).listDrawingVersions(1L, 2L);
    }

    @Test
    void drawingDownload_withProductCategory_delegatesCategoryOverload() throws Exception {
        mockMvc.perform(get("/design/workorder/1/package/2/drawing/download")
                        .param("productCategory", "17.1"))
                .andExpect(status().isOk());

        verify(docService).downloadDrawing(eq(1L), eq(2L), eq("17.1"), any());
        verify(docService, never()).downloadDrawing(eq(1L), eq(2L), any());
    }

    @Test
    void drawingPreview_withProductCategory_delegatesCategoryOverload() throws Exception {
        mockMvc.perform(get("/design/workorder/1/package/2/drawing/preview-url")
                        .param("productCategory", "17.2"))
                .andExpect(status().isOk());

        verify(docService).getDrawingPreviewUrl(1L, 2L, "17.2");
        verify(docService, never()).getDrawingPreviewUrl(1L, 2L);
    }

    @Test
    void drawingVersions_withProductCategory_delegatesCategoryOverload() throws Exception {
        mockMvc.perform(get("/design/workorder/1/package/2/drawing/versions")
                        .param("productCategory", "17.1"))
                .andExpect(status().isOk());

        verify(docService).listDrawingVersions(1L, 2L, "17.1");
        verify(docService, never()).listDrawingVersions(1L, 2L);
    }

    @Test
    void uploadRevisedDrawing_withProductCategory_delegatesCategoryOverload() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "drawing.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1});

        mockMvc.perform(multipart("/design/workorder/1/package/2/drawing/upload-revised/3")
                        .file(file)
                        .param("productCategory", "17.2"))
                .andExpect(status().isOk());

        verify(docService).uploadReviewedRevision(eq(1L), eq(2L), eq(null), eq(3L), eq("17.2"), eq(true), eq(null), any());
        verify(docService, never()).uploadRevisedDrawing(eq(1L), eq(2L), eq(3L), any());
    }

    @Test
    void confirmDrawing_withProductCategory_delegatesCategoryOverload() throws Exception {
        mockMvc.perform(post("/design/workorder/1/package/2/drawing/confirm/3")
                        .param("productCategory", "17.1"))
                .andExpect(status().isOk());

        verify(docService).confirmReviewedFile(1L, 2L, null, 3L, "17.1", true, null);
        verify(docService, never()).confirmDrawing(1L, 2L, 3L);
    }

    @Test
    void screenshotQuery_delegatesPackageAndFileIds() throws Exception {
        mockMvc.perform(get("/design/workorder/1/package/2/files/3/screenshot"))
                .andExpect(status().isOk());
        verify(docService).getScreenshot(1L, 2L, null, 3L);
    }
}
