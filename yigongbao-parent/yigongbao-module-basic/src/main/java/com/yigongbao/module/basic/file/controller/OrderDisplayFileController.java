package com.yigongbao.module.basic.file.controller;

import com.yigongbao.module.basic.file.service.FileService;
import com.yigongbao.common.enums.ErrorCodeEnum;
import com.yigongbao.common.exception.BusinessException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class OrderDisplayFileController {
    private final FileService files;

    @GetMapping("/files/public/order-display/{ticket}")
    public void download(@PathVariable String ticket, HttpServletResponse response) throws IOException {
        try {
            files.downloadDisplayFile(ticket, response);
        } catch (BusinessException ex) {
            if (!ErrorCodeEnum.ATTACHMENT_NOT_FOUND.getCode().equals(ex.getCode()) || response.isCommitted()) throw ex;
            response.setHeader("Cache-Control", "private, no-store");
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        }
    }
}
