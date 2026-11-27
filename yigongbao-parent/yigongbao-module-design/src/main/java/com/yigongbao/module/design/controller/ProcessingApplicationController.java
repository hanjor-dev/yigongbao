package com.yigongbao.module.design.controller;
import java.util.List;

import com.yigongbao.common.result.Result;
import com.yigongbao.framework.annotation.RequirePermission;
import com.yigongbao.framework.annotation.OperationLog;
import com.yigongbao.common.enums.OperationTypeEnum;
import com.yigongbao.module.design.dto.ProcessingApplicationDocumentDTO;
import com.yigongbao.module.design.dto.ProcessingApplicationSaveDTO;
import com.yigongbao.module.design.service.ProcessingApplicationService;
import com.yigongbao.module.design.vo.ProcessingApplicationDocumentVO;
import com.yigongbao.module.design.vo.ProcessingApplicationVO;
import org.springframework.web.multipart.MultipartFile;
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
        return Result.success(service.save(orderId, packageId, batchId, dto));
    }

    @PostMapping("/document")
    @RequirePermission("design:ProcessingApplicationView")
    public Result<ProcessingApplicationDocumentVO> document(@PathVariable Long orderId, @PathVariable Long packageId,
                                                           @RequestParam(required = false) Long batchId,
                                                           @RequestBody @Valid ProcessingApplicationDocumentDTO dto) {
        return Result.success(service.document(orderId, packageId, batchId, dto.expectedRevision()));
    }

    @OperationLog(module = "设计管理", businessType = OperationTypeEnum.UPDATE, operation = "确认加工申请单")
    @PostMapping("/document/{documentId}/confirm")
    @RequirePermission("design:ProcessingApplicationEdit")
    public Result<ProcessingApplicationDocumentVO> confirm(@PathVariable Long orderId, @PathVariable Long packageId,
            @PathVariable Long documentId, @RequestParam(required = false) Long batchId,
            @RequestBody @Valid ProcessingApplicationDocumentDTO dto) {
        return Result.success(service.confirm(orderId, packageId, batchId, documentId, dto.expectedRevision()));
    }

    @GetMapping("/documents")
    @RequirePermission("design:ProcessingApplicationView")
    public Result<List<ProcessingApplicationDocumentVO>> history(@PathVariable Long orderId, @PathVariable Long packageId,
                                                                          @RequestParam(required = false) Long batchId) {
        return Result.success(service.history(orderId, packageId, batchId));
    }

    @PostMapping(value = "/document/revision", consumes = "multipart/form-data")
    @RequirePermission("design:ProcessingApplicationEdit")
    public Result<ProcessingApplicationDocumentVO> revise(@PathVariable Long orderId, @PathVariable Long packageId,
            @RequestParam(required = false) Long batchId, @RequestParam int expectedRevision, @RequestParam MultipartFile file) {
        return Result.success(service.revise(orderId, packageId, batchId, expectedRevision, file));
    }

    @GetMapping("/document/{documentId}/download")
    @RequirePermission("design:ProcessingApplicationView")
    public void download(@PathVariable Long orderId, @PathVariable Long packageId, @PathVariable Long documentId,
                         HttpServletResponse response) throws IOException {
        service.download(orderId, packageId, documentId, response);
    }
}
