package com.yigongbao.module.basic.file.controller;

import com.yigongbao.module.basic.BasicTestApplication;
import com.yigongbao.module.basic.file.service.FileService;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = BasicTestApplication.class, properties = "satoken.interceptor.enable=true")
@ActiveProfiles("test")
@AutoConfigureMockMvc
class OrderDisplayFileControllerTest {
    @Autowired MockMvc mvc;
    @MockBean FileService files;

    @Test
    void genericMetadataAndItsFileLinksRequireLogin() throws Exception {
        for (var request : java.util.List.of(get("/basic/file/123"), get("/basic/file/download/123"),
                get("/basic/file/preview/123"), get("/basic/file/preview/123").param("thumbnail", "true"),
                post("/basic/file/list").contentType("application/json").content("{\"bizType\":\"10.20\",\"bizId\":1}"))) {
            mvc.perform(request).andExpect(jsonPath("$.code").value(401));
        }
        verifyNoInteractions(files);
    }

    @Test
    void servesTicketWithoutViewerLoginThroughThePublicFileRoute() throws Exception {
        String ticket = java.util.UUID.randomUUID().toString();
        byte[] png = {1, 4, 1, 5};
        doAnswer(call -> {
            HttpServletResponse response = call.getArgument(1);
            response.setContentType("image/png");
            response.getOutputStream().write(png);
            return null;
        }).when(files).downloadDisplayFile(eq(ticket), any());
        mvc.perform(get("/api/files/public/order-display/" + ticket).contextPath("/api")
                        .header("Origin", "https://viewer.example.test"))
                .andExpect(status().isOk()).andExpect(content().bytes(png))
                .andExpect(header().string("Access-Control-Allow-Origin", "https://viewer.example.test"));
        verify(files).downloadDisplayFile(eq(ticket), any());
        doThrow(new com.yigongbao.common.exception.BusinessException(
                com.yigongbao.common.enums.ErrorCodeEnum.ATTACHMENT_NOT_FOUND))
                .when(files).downloadDisplayFile(eq(ticket), any());
        mvc.perform(get("/api/files/public/order-display/" + ticket).contextPath("/api"))
                .andExpect(status().isNotFound()).andExpect(content().bytes(new byte[0]));

    }
}
