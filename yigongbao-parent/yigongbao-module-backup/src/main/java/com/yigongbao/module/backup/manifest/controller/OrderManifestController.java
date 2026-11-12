package com.yigongbao.module.backup.manifest.controller;

import com.yigongbao.module.backup.common.response.InternalApiResponse;
import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.manifest.ManifestResolutionException;
import com.yigongbao.module.backup.manifest.OrderManifestService;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.ManifestConfirmation;
import com.yigongbao.module.backup.manifest.model.OrderManifest;
import com.yigongbao.module.backup.manifest.model.RelationGap;
import com.yigongbao.module.basic.file.entity.FileDetail;
import com.yigongbao.module.basic.file.mapper.FileDetailMapper;
import com.yigongbao.module.basic.file.service.FileDownloadUrlService;
import com.yigongbao.module.basic.file.service.impl.FileRecorderService;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 线上订单清单接口；向本地备份系统暴露完整订单业务快照和文件资产关系。 */
@RestController
@RequestMapping("/internal/backup/v1/orders")
public class OrderManifestController {
    private final OrderManifestService service;
    private final FileDetailMapper fileMapper;
    private final FileRecorderService fileRecorder;
    private final FileDownloadUrlService downloadUrls;

    public OrderManifestController(OrderManifestService service, FileDetailMapper fileMapper,
                                   FileRecorderService fileRecorder, FileDownloadUrlService downloadUrls) {
        this.service = service;
        this.fileMapper = fileMapper;
        this.fileRecorder = fileRecorder;
        this.downloadUrls = downloadUrls;
    }

    /** 生成当前正式订单的只读清单，清单摘要作为恢复和备份幂等依据。 */
    @GetMapping("/{orderId}/manifest")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ResponseEntity<InternalApiResponse<ManifestResponse>> get(@PathVariable Long orderId) {
        return ResponseEntity.ok(InternalApiResponse.success(toResponse(service.createManifest(orderId)), "backup-manifest"));
    }

    /** 仅供显式降级任务调用；不会由严格接口自动回退。 */
    @GetMapping("/{orderId}/manifest/degraded")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ResponseEntity<InternalApiResponse<ManifestResponse>> getDegraded(@PathVariable Long orderId) {
        return ResponseEntity.ok(InternalApiResponse.success(
                toResponse(service.createDegradedManifest(orderId)), "backup-manifest-degraded"));
    }

    /** 数据关系残缺属于不可重试的业务异常，避免客户端将其误判为临时 500。 */
    @ExceptionHandler(ManifestResolutionException.class)
    public ResponseEntity<InternalApiResponse<Void>> relationBroken(ManifestResolutionException failure) {
        String requestId = UUID.randomUUID().toString();
        var details = List.of(new InternalApiResponse.ErrorDetail("orderAssetRelation", safeReason(failure.getMessage())));
        BackupErrorCode code = failure.errorCode();
        return ResponseEntity.status(code.getHttpStatus())
                .body(InternalApiResponse.error(code, requestId, null, details));
    }

    private static String safeReason(String message) {
        if (message == null || message.isBlank()) return "订单文件关系无法解析";
        return message.substring(0, Math.min(message.length(), 500));
    }

    /** 确认本地已按同一清单完成下载，防止线上清单在确认窗口内发生变化。 */
    @PostMapping("/{orderId}/manifest/{revision}/confirm")
    public ResponseEntity<InternalApiResponse<ManifestConfirmation>> confirm(
            @PathVariable Long orderId,
            @PathVariable String revision,
            @RequestBody ConfirmCommand command) {
        if (command == null || command.manifestJcsSha256() == null || command.objectIdentityDigest() == null) {
            throw new IllegalArgumentException("清单确认摘要不能为空");
        }
        if (!revision.equals(command.manifestJcsSha256())) {
            throw new IllegalArgumentException("清单版本与摘要不一致");
        }
        return ResponseEntity.ok(InternalApiResponse.success(
                service.confirmManifest(orderId, revision, command.objectIdentityDigest()), "backup-manifest-confirm"));
    }

    @PostMapping("/{orderId}/manifest/degraded/{revision}/confirm")
    public ResponseEntity<InternalApiResponse<ManifestConfirmation>> confirmDegraded(
            @PathVariable Long orderId,
            @PathVariable String revision,
            @RequestBody DegradedConfirmCommand command) {
        if (command == null || command.manifestJcsSha256() == null
                || command.relationshipStateHash() == null) {
            throw new IllegalArgumentException("降级清单确认摘要不能为空");
        }
        if (!revision.equals(command.manifestJcsSha256())) {
            throw new IllegalArgumentException("清单版本与摘要不一致");
        }
        return ResponseEntity.ok(InternalApiResponse.success(service.confirmDegradedManifest(
                orderId, revision, command.relationshipStateHash()), "backup-manifest-degraded-confirm"));
    }

    private ManifestResponse toResponse(OrderManifest manifest) {
        List<String> assetIds = manifest.assets().stream().map(ManifestAsset::assetId).distinct().toList();
        Map<String, FileDetail> details = (assetIds.isEmpty() ? List.<FileDetail>of() : fileMapper.selectBatchIds(assetIds))
                .stream().collect(java.util.stream.Collectors.toMap(FileDetail::getId, item -> item));
        List<AssetResponse> assets = manifest.assets().stream()
                .map(asset -> toAssetResponse(asset, details.get(asset.assetId()))).toList();
        return new ManifestResponse(manifest.revision(), manifest.revision(), manifest.identityDigest(),
                manifest.schemaVersion(), manifest.backupCompleteness().name(), manifest.relationGaps(),
                manifest.relationGapCount(), manifest.relationGapHash(), manifest.relationshipStateHash(),
                manifest.orderId(), manifest.order(), manifest.order(), manifest.orderDisplay(), assets, Map.of());
    }

    private AssetResponse toAssetResponse(ManifestAsset asset, FileDetail detail) {
        String platform = detail == null || detail.getPlatform() == null ? "UNKNOWN" : detail.getPlatform();
        String objectKey = detail == null ? asset.objectKey()
                : String.join("", value(detail.getBasePath()), value(detail.getPath()), value(detail.getFilename()));
        String version = detail == null || detail.getUpdateTime() == null ? "*" : detail.getUpdateTime().toString();
        return new AssetResponse(asset.assetId(), numericId(asset.assetId()), asset.assetType(),
                asset.originalFilename(), asset.size(), asset.contentSha256(),
                new SourceObject(platform, "", objectKey, version, presignedUrl(asset, detail)), asset.relations());
    }

    /** 为每次清单请求签发短时效只读地址，不向本地系统暴露永久访问凭据。 */
    private String presignedUrl(ManifestAsset asset, FileDetail detail) {
        String url = detail == null ? null
                : downloadUrls.generate(fileRecorder.toFileInfo(detail), asset.originalFilename());
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("无法为备份文件生成预签名下载地址: " + asset.assetId());
        }
        return url;
    }

    private static String value(String value) { return value == null ? "" : value; }

    private static Long numericId(String value) {
        try { return value == null ? null : Long.valueOf(value); }
        catch (NumberFormatException ignored) { return null; }
    }

    public record ConfirmCommand(String manifestJcsSha256, String objectIdentityDigest) {}

    public record DegradedConfirmCommand(String manifestJcsSha256, String relationshipStateHash) {}

    public record ManifestResponse(String manifestRevision, String manifestJcsSha256,
                                   String objectIdentityDigest, long manifestSchemaVersion,
                                   String backupCompleteness, List<RelationGap> relationGaps,
                                   int relationGapCount, String relationGapHash,
                                   String relationshipStateHash, long orderId,
                                   Map<String, Object> order, Map<String, Object> orderRaw,
                                   Map<String, Object> orderDisplay, List<AssetResponse> assets,
                                   Map<String, Object> downloadGrant) {}

    public record AssetResponse(String assetIdentity, Long sourceFileId, String assetType,
                                String originalFilename, long size, String sha256,
                                SourceObject sourceObject, List<Map<String, Object>> relations) {}

    public record SourceObject(String platform, String bucket, String objectKey,
                               String versionIdentity, String url) {}

}
