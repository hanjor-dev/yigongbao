package com.yigongbao.module.backup.receipt.controller;

import com.yigongbao.module.backup.common.response.InternalApiResponse;
import com.yigongbao.module.backup.receipt.ReceiptService;
import com.yigongbao.module.backup.receipt.ReceiptConflictException;
import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptEntity;
import com.yigongbao.module.backup.receipt.model.ReceiptCommand;
import com.yigongbao.module.backup.manifest.model.BackupCompleteness;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ExceptionHandler;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/** 接收本地备份系统提交的不可变订单备份凭证。 */
@RestController
@RequestMapping("/internal/backup/v1/receipts")
@Slf4j
public class ReceiptController {
    private final ReceiptService service;

    public ReceiptController(ReceiptService service) {
        this.service = service;
    }

    /** 幂等登记已完整写入热备存储的订单包。 */
    @PutMapping("/{orderId}")
    public ResponseEntity<InternalApiResponse<OrderBackupReceiptEntity>> put(
            @PathVariable Long orderId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody ReceiptPutRequest request) {
        if (request == null || request.completedAt() == null) {
            throw new IllegalArgumentException("凭证完成时间不能为空");
        }
        java.util.List<ReceiptObjectRequest> objects = request.objects() == null
                ? java.util.List.of() : request.objects();
        ReceiptCommand command = new ReceiptCommand(orderId, request.manifestRevision(),
                request.manifestSha256(), request.packageSha256(), request.fileCount(),
                request.totalSize(), idempotencyKey, 1,
                request.backupCompleteness() == null ? BackupCompleteness.COMPLETE : request.backupCompleteness(),
                request.relationGapCount(), request.relationGapHash(), request.relationshipStateHash(),
                request.completedAt().toLocalDateTime(),
                objects.stream().map(item -> new ReceiptCommand.ReceiptObject(
                        item.assetIdentity(), item.fileId(), item.assetType(), item.platform(), item.bucket(),
                        item.objectKey(), item.versionIdentity(), item.sizeBytes(), item.sha256())).toList());
        return ResponseEntity.ok(InternalApiResponse.success(service.put(command), "backup-receipt"));
    }

    /** 与内部OpenAPI一致的订单备份凭证请求。 */
    public record ReceiptPutRequest(String manifestRevision, String manifestSha256,
                                    String packageSha256, int fileCount, long totalSize,
                                    BackupCompleteness backupCompleteness,
                                    int relationGapCount, String relationGapHash,
                                    String relationshipStateHash,
                                    java.time.OffsetDateTime completedAt,
                                    java.util.List<ReceiptObjectRequest> objects) { }

    /** 单个源对象的下载校验证据。 */
    public record ReceiptObjectRequest(String assetIdentity, Long fileId, String assetType,
                                       String platform, String bucket, String objectKey,
                                       String versionIdentity, long sizeBytes, String sha256) { }

    /** 将可预期的版本/幂等冲突返回为稳定 409 契约，避免被误报为系统 500。 */
    @ExceptionHandler(ReceiptConflictException.class)
    public ResponseEntity<InternalApiResponse<Void>> handleConflict(
            ReceiptConflictException exception, HttpServletRequest request) {
        BackupErrorCode code = exception.errorCode();
        Object requestId = request.getAttribute("backup.security.requestId");
        log.warn("线上备份回执业务冲突｜请求ID={}｜错误码={}｜HTTP状态={}｜中文原因={}",
                requestId == null ? "backup-receipt" : requestId, code.getCode(),
                code.getHttpStatus().value(), exception.getMessage());
        return ResponseEntity.status(code.getHttpStatus())
                .body(InternalApiResponse.error(code,
                        requestId == null ? "backup-receipt" : requestId.toString()));
    }
}
