package com.yigongbao.module.backup.restore.controller;

import com.yigongbao.module.backup.common.response.InternalApiResponse;
import com.yigongbao.module.backup.restore.RestoreSessionService;
import com.yigongbao.module.backup.restore.RestoreProtocolException;
import com.yigongbao.module.backup.common.response.InternalApiResponse.ErrorDetail;
import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.util.List;

/** 供本地备份服务调用的线上恢复会话接口。 */
@RestController
@RequestMapping("/internal/restore/v1")
@RequiredArgsConstructor
@Slf4j
public class RestoreController {
    private final RestoreSessionService service;

    /** 固化本次恢复计划并返回每个资产的 COS PUT 预签名地址。 */
    @PostMapping("/orders/{orderId}/prepare")
    public ResponseEntity<InternalApiResponse<PrepareResponse>> prepare(
            @PathVariable Long orderId, @RequestBody Prepare command,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        log.info("收到恢复准备请求｜订单ID={}｜清单版本={}", orderId, command.manifestRevision());
        RestoreSessionService.RestoreSession session = service.prepare(orderId,
                new RestoreSessionService.PrepareCommand(command.manifestRevision(), command.manifestSha256(),
                        command.conflictPolicy(), command.requestDigest(), command.assetSetDigest(), command.relationSetHash(),
                        command.manifestSchemaVersion(), command.backupCompleteness(),
                        command.relationshipStateHash(), command.relationGaps(),
                        command.assets()),
                idempotencyKey);
        List<UploadTarget> targets = session.uploadTargets().entrySet().stream()
                .map(item -> new UploadTarget(item.getKey(), item.getValue(),
                        session.uploadObjectKeys().get(item.getKey()))).toList();
        return ResponseEntity.ok(InternalApiResponse.success(new PrepareResponse(session.id(), session.status(),
                session.signedPlanDigest(), session.relationSetHash(), targets), "restore-prepare"));
    }

    /** 查询持久化会话，供本地服务处理提交结果未知场景。 */
    @GetMapping("/sessions/{id}")
    public ResponseEntity<InternalApiResponse<RestoreSessionService.RestoreSession>> get(@PathVariable String id) {
        return ResponseEntity.ok(InternalApiResponse.success(service.get(id), "restore-get"));
    }

    /** 仅在本计划所有对象均上传成功后提交文件地址变更。 */
    @PostMapping("/sessions/{id}/commit")
    public ResponseEntity<InternalApiResponse<RestoreSessionService.RestoreSession>> commit(
            @PathVariable String id, @RequestBody Commit command,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return ResponseEntity.ok(InternalApiResponse.success(service.commit(id,
                new RestoreSessionService.CommitCommand(command.signedPlanDigest(), command.uploads()), idempotencyKey),
                "restore-commit"));
    }

    /** 终止尚未提交的会话，不删除已上传 COS 对象。 */
    @PostMapping("/sessions/{id}/abort")
    public ResponseEntity<InternalApiResponse<RestoreSessionService.RestoreSession>> abort(
            @PathVariable String id, @RequestBody Abort command) {
        return ResponseEntity.ok(InternalApiResponse.success(service.abort(id, command.reason()), "restore-abort"));
    }

    /** Prepare 请求字段与本地备份服务保持一一对应。 */
    public record Prepare(String manifestRevision, String manifestSha256, String conflictPolicy,
                          String requestDigest, String assetSetDigest, String relationSetHash,
                          int manifestSchemaVersion, String backupCompleteness,
                          String relationshipStateHash, List<RestoreSessionService.RelationGap> relationGaps,
                          List<RestoreSessionService.RestoreAsset> assets) {}
    /** Commit 只接受当前已签名计划中的对象上传证据。 */
    public record Commit(String signedPlanDigest, List<RestoreSessionService.UploadedAsset> uploads) {}
    /** 会话终止原因。 */
    public record Abort(String reason) {}
    /** prepare 成功响应；数组结构与本地 HttpOnlineRestoreClient 的上传计划解析一致。 */
    public record PrepareResponse(String sessionId, String status, String signedPlanDigest, String relationSetHash,
                                  List<UploadTarget> uploadTargets) {}
    /** 预签名上传地址及其由线上计划固定的对象键，客户端不得从 URL 反推对象键。 */
    public record UploadTarget(String assetIdentity, String url, String objectKey) {}

    /** 将可预期的恢复协议失败转为本地服务可识别、可分类处理的错误信封。 */
    @ExceptionHandler(RestoreProtocolException.class)
    public ResponseEntity<InternalApiResponse<Void>> restoreFailure(RestoreProtocolException failure) {
        return ResponseEntity.status(failure.errorCode().getHttpStatus()).body(InternalApiResponse.error(
                failure.errorCode(), java.util.UUID.randomUUID().toString(), null,
                List.of(new ErrorDetail("restore", failure.getMessage()))));
    }

    /**
     * 参数缺失和非法状态同样是协议可预期失败，不能落入全局 500 并让本地任务误判为未知网络异常。
     */
    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<InternalApiResponse<Void>> restoreStateFailure(RuntimeException failure) {
        return ResponseEntity.status(BackupErrorCode.STATE_CONFLICT.getHttpStatus()).body(InternalApiResponse.error(
                BackupErrorCode.STATE_CONFLICT, java.util.UUID.randomUUID().toString(), null,
                List.of(new ErrorDetail("restore", failure.getMessage()))));
    }
}
