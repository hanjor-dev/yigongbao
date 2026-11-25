package com.yigongbao.module.design.controller;

import com.yigongbao.common.result.Result;
import com.yigongbao.framework.annotation.RequirePermission;
import com.yigongbao.module.design.dto.ProcessingApplicationDocumentDTO;
import com.yigongbao.module.design.dto.ProcessingApplicationSaveDTO;
import com.yigongbao.module.design.service.ProcessingApplicationService;
import com.yigongbao.module.design.vo.ProcessingApplicationDocumentVO;
import com.yigongbao.module.design.vo.ProcessingApplicationVO;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/design/workorder/{orderId}/package/{packageId}/processing-application")
@RequiredArgsConstructor
public class ProcessingApplicationController {
    private final ProcessingApplicationService service;

    @GetMapping
    public Result<ProcessingApplicationVO> get(@PathVariable Long orderId, @PathVariable Long packageId,
                                               @RequestParam(required = false) Long batchId) {
        return Result.success(service.get(orderId, packageId, batchId));
    }

    @PostMapping
    @RequirePermission("design:ProcessingApplicationEdit")
    public Result<ProcessingApplicationVO> save(@PathVariable Long orderId, @PathVariable Long packageId,
                                                @RequestParam(required = false) Long batchId,
                                                @RequestBody @Valid ProcessingApplicationSaveDTO dto) {
        return Result.success(service.saveDraft(orderId, packageId, batchId, dto));
    }

    @PostMapping("/document")
    @RequirePermission("design:ProcessingApplicationView")
    public Result<ProcessingApplicationDocumentVO> document(@PathVariable Long orderId, @PathVariable Long packageId,
                                                           @RequestParam(required = false) Long batchId,
                                                           @RequestBody @Valid ProcessingApplicationDocumentDTO dto) {
        return Result.success(service.document(orderId, packageId, batchId, dto.expectedRevision()));
    }

    @GetMapping("/document/{documentId}/download")
    @RequirePermission("design:ProcessingApplicationView")
    public void download(@PathVariable Long orderId, @PathVariable Long packageId, @PathVariable Long documentId,
                         HttpServletResponse response) throws IOException {
        service.download(orderId, packageId, documentId, response);
    }
}
