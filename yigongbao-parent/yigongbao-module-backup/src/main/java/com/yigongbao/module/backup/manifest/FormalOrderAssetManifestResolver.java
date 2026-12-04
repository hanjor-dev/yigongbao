package com.yigongbao.module.backup.manifest;

import com.yigongbao.module.design.mapper.ProcessingApplicationMapper;
import com.yigongbao.module.design.mapper.ProcessingApplicationDocumentMapper;
import com.yigongbao.module.design.entity.ProcessingApplicationEntity;
import com.yigongbao.module.design.entity.ProcessingApplicationDocumentEntity;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.OrderAssetResolution;
import com.yigongbao.module.backup.manifest.model.RelationGap;
import com.yigongbao.module.basic.file.entity.FileDetail;
import com.yigongbao.module.basic.file.mapper.FileDetailMapper;
import com.yigongbao.module.design.entity.DesignDrawingEntity;
import com.yigongbao.module.design.entity.DesignInstructionEntity;
import com.yigongbao.module.design.entity.DesignModelEntity;
import com.yigongbao.module.design.entity.DesignPackageEntity;
import com.yigongbao.module.design.entity.DesignPackageFileEntity;
import com.yigongbao.module.design.entity.DesignPackageFileScreenshotEntity;
import com.yigongbao.module.design.mapper.DesignDrawingMapper;
import com.yigongbao.module.design.mapper.DesignInstructionMapper;
import com.yigongbao.module.design.mapper.DesignModelMapper;
import com.yigongbao.module.design.mapper.DesignPackageFileMapper;
import com.yigongbao.module.design.mapper.DesignPackageFileScreenshotMapper;
import com.yigongbao.module.design.mapper.DesignPackageMapper;
import com.yigongbao.module.order.entity.OrderFileEntity;
import com.yigongbao.module.order.mapper.OrderFileMapper;
import com.yigongbao.module.production.record.entity.ProductionRecordEntity;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 逐条枚举正式订单文件关系；严格读取与降级读取共享同一份关系事实。 */
@Component
public class FormalOrderAssetManifestResolver implements ManifestAssetResolver {
    private static final Pattern SHA256_PATTERN = Pattern.compile(
            "\\\"(?:sha256|SHA256|sha-256|SHA-256)\\\"\\s*:\\s*\\\"([0-9a-fA-F]{64})\\\"");

    private final FileDetailMapper fileMapper;
    private final OrderFileMapper orderFileMapper;
    private final DesignPackageMapper packageMapper;
    private final DesignPackageFileMapper packageFileMapper;
    private final DesignPackageFileScreenshotMapper screenshotMapper;
    private final DesignModelMapper modelMapper;
    private final DesignInstructionMapper instructionMapper;
    private final DesignDrawingMapper drawingMapper;
    private final ProductionRecordMapper productionMapper;
    private final ProcessingApplicationMapper processingApplications;
    private final ProcessingApplicationDocumentMapper processingDocuments;

    public FormalOrderAssetManifestResolver(FileDetailMapper fileMapper, OrderFileMapper orderFileMapper,
                                            DesignPackageMapper packageMapper,
                                            DesignPackageFileMapper packageFileMapper,
                                            DesignPackageFileScreenshotMapper screenshotMapper,
                                            DesignModelMapper modelMapper,
                                            DesignInstructionMapper instructionMapper,
                                            DesignDrawingMapper drawingMapper,
                                            ProductionRecordMapper productionMapper,
                                            ProcessingApplicationMapper processingApplications,
                                            ProcessingApplicationDocumentMapper processingDocuments) {
        this.processingApplications = Objects.requireNonNull(processingApplications);
        this.processingDocuments = Objects.requireNonNull(processingDocuments);
        this.fileMapper = Objects.requireNonNull(fileMapper);
        this.orderFileMapper = Objects.requireNonNull(orderFileMapper);
        this.packageMapper = Objects.requireNonNull(packageMapper);
        this.packageFileMapper = Objects.requireNonNull(packageFileMapper);
        this.screenshotMapper = Objects.requireNonNull(screenshotMapper);
        this.modelMapper = Objects.requireNonNull(modelMapper);
        this.instructionMapper = Objects.requireNonNull(instructionMapper);
        this.drawingMapper = Objects.requireNonNull(drawingMapper);
        this.productionMapper = Objects.requireNonNull(productionMapper);
    }

    @Override
    public String assetType() {
        return "file";
    }

    @Override
    public List<ManifestAsset> resolve(OrderMainEntity order) {
        OrderAssetResolution result = resolveWithGaps(order);
        if (!result.relationGaps().isEmpty()) {
            RelationGap first = result.relationGaps().getFirst();
            throw new ManifestResolutionException("订单文件关系不完整: " + first.reasonCode()
                    + " (" + first.reason() + ")");
        }
        return result.assets();
    }

    @Override
    public OrderAssetResolution resolveWithGaps(OrderMainEntity order) {
        return resolveWithGaps(order, false);
    }

    @Override
    public OrderAssetResolution resolveWithGapsForUpdate(OrderMainEntity order) {
        return resolveWithGaps(order, true);
    }

    private OrderAssetResolution resolveWithGaps(OrderMainEntity order, boolean forUpdate) {
        if (order == null || order.getId() == null) {
            throw new ManifestResolutionException("订单不能为空");
        }
        List<RelationCandidate> candidates = enumerateRelations(order.getId(), forUpdate);
        List<ManifestAsset> assets = new ArrayList<>();
        List<RelationGap> gaps = new ArrayList<>();
        ResolvedFiles resolved = resolveFiles(candidates, forUpdate);
        for (RelationCandidate candidate : candidates) {
            resolveCandidate(candidate, assets, gaps, resolved);
        }
        return new OrderAssetResolution(assets, gaps);
    }

    private List<RelationCandidate> enumerateRelations(Long orderId, boolean forUpdate) {
        List<RelationCandidate> candidates = new ArrayList<>();
        List<DesignPackageEntity> packages = requireList(packageMapper.selectList(
                lock(active(DesignPackageEntity.class).eq(DesignPackageEntity::getOrderId, orderId)
                        .eq(DesignPackageEntity::getIsDeleted, 0), forUpdate)), "设计包");
        List<Long> packageIds = packages.stream().map(DesignPackageEntity::getId)
                .filter(Objects::nonNull).toList();

        for (OrderFileEntity relation : requireList(orderFileMapper.selectList(
                lock(active(OrderFileEntity.class).eq(OrderFileEntity::getOrderId, orderId)
                        .eq(OrderFileEntity::getIsDeleted, 0), forUpdate)), "订单文件")) {
            addFile(candidates, RelationKind.ORDER_FILE, relation.getId(), relation.getFileCategory(),
                    relation.getFileId(), true);
        }
        for (DesignPackageEntity relation : packages) {
            addFile(candidates, RelationKind.DESIGN_PACKAGE, relation.getId(), relation.getPackageCode(),
                    relation.getFileId(), true);
        }

        List<DesignPackageFileEntity> packageFiles = packageIds.isEmpty() ? List.of() : requireList(
                packageFileMapper.selectList(lock(active(DesignPackageFileEntity.class)
                        .in(DesignPackageFileEntity::getPackageId, packageIds)
                        .eq(DesignPackageFileEntity::getIsDeleted, 0), forUpdate)), "设计包文件");
        for (DesignPackageFileEntity relation : packageFiles) {
            addFile(candidates, RelationKind.DESIGN_PACKAGE_FILE, relation.getId(), relation.getFilePath(),
                    relation.getFileId(), true);
        }

        List<Long> packageFileIds = packageFiles.stream().map(DesignPackageFileEntity::getId)
                .filter(Objects::nonNull).toList();
        if (!packageFileIds.isEmpty()) {
            for (DesignPackageFileScreenshotEntity relation : requireList(screenshotMapper.selectList(
                    lock(active(DesignPackageFileScreenshotEntity.class)
                            .in(DesignPackageFileScreenshotEntity::getPackageFileId, packageFileIds)
                            .eq(DesignPackageFileScreenshotEntity::getIsDeleted, 0), forUpdate)), "设计截图")) {
                addFile(candidates, RelationKind.DESIGN_SCREENSHOT, relation.getId(), null,
                        relation.getFileId(), true);
            }
        }

        for (DesignModelEntity relation : requireList(modelMapper.selectList(lock(active(DesignModelEntity.class)
                .eq(DesignModelEntity::getOrderId, orderId).eq(DesignModelEntity::getIsDeleted, 0), forUpdate)), "设计模型")) {
            addFile(candidates, RelationKind.DESIGN_MODEL, relation.getId(), null, relation.getFileId(), true);
        }
        for (DesignInstructionEntity relation : requireList(instructionMapper.selectList(
                lock(active(DesignInstructionEntity.class).eq(DesignInstructionEntity::getOrderId, orderId)
                        .eq(DesignInstructionEntity::getIsDeleted, 0), forUpdate)), "设计说明")) {
            addFile(candidates, RelationKind.DESIGN_INSTRUCTION_TEMPLATE, relation.getId(), null,
                    relation.getTemplateFileId(), false);
            addFile(candidates, RelationKind.DESIGN_INSTRUCTION_REVISED, relation.getId(), null,
                    relation.getRevisedFileId(), false);
        }
        for (DesignDrawingEntity relation : requireList(drawingMapper.selectList(lock(active(DesignDrawingEntity.class)
                .eq(DesignDrawingEntity::getOrderId, orderId).eq(DesignDrawingEntity::getIsDeleted, 0), forUpdate)), "设计图纸")) {
            addFile(candidates, RelationKind.DESIGN_DRAWING_TEMPLATE, relation.getId(), null,
                    relation.getTemplateFileId(), false);
            addFile(candidates, RelationKind.DESIGN_DRAWING_QR, relation.getId(), null,
                    relation.getQrFileId(), false);
            addFile(candidates, RelationKind.DESIGN_DRAWING_REVISED, relation.getId(), null,
                    relation.getRevisedFileId(), false);
        }
        var archived = requireList(processingApplications.selectList(lock(active(ProcessingApplicationEntity.class)
                .eq(ProcessingApplicationEntity::getOrderId, orderId).eq(ProcessingApplicationEntity::getStatus, "ARCHIVED")
                .eq(ProcessingApplicationEntity::getIsDeleted, 0), forUpdate)), "已归档加工申请");
        var ids = archived.stream().map(ProcessingApplicationEntity::getArchivedDocumentId).filter(Objects::nonNull).toList();
        Map<Long, ProcessingApplicationDocumentEntity> versions = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            requireList(processingDocuments.selectList(lock(active(ProcessingApplicationDocumentEntity.class)
                    .in(ProcessingApplicationDocumentEntity::getId, ids)
                    .eq(ProcessingApplicationDocumentEntity::getIsDeleted, 0), forUpdate)), "归档加工单文件")
                    .forEach(document -> versions.put(document.getId(), document));
        }
        for (var app : archived) {
            var doc = versions.get(app.getArchivedDocumentId());
            String fileId = doc != null && Objects.equals(app.getId(), doc.getApplicationId())
                    && Objects.equals(app.getRevision(), doc.getRevision()) ? doc.getFileId() : null;
            addFile(candidates, RelationKind.PROCESSING_APPLICATION_DOCUMENT, app.getId(), null, fileId, true);
        }
        for (ProductionRecordEntity relation : requireList(productionMapper.selectList(
                lock(active(ProductionRecordEntity.class).eq(ProductionRecordEntity::getOrderId, orderId)
                        .eq(ProductionRecordEntity::getIsDeleted, 0), forUpdate)), "生产记录")) {
            if (hasText(relation.getFlowCardFileUrl())) {
                candidates.add(candidate(RelationKind.FLOW_CARD, relation.getId(), null,
                        TargetMode.URL, relation.getFlowCardFileUrl()));
            }
        }
        return deduplicate(candidates);
    }

    private void addFile(List<RelationCandidate> candidates, RelationKind kind, Long sourceId,
                         String relationValue, String fileId, boolean required) {
        if (required || hasText(fileId)) {
            candidates.add(candidate(kind, sourceId, relationValue, TargetMode.FILE_ID, fileId));
        }
    }

    private RelationCandidate candidate(RelationKind kind, Long sourceId, String relationValue,
                                        TargetMode targetMode, String target) {
        if (sourceId == null || sourceId < 0) {
            throw new ManifestResolutionException(kind.name() + " 来源记录缺少稳定主键");
        }
        String sourceRecordId = sourceId.toString();
        String ownerKey;
        try {
            ownerKey = RelationshipStateHasher.relationOwnerKey(kind.name(), sourceRecordId);
        } catch (IllegalArgumentException ex) {
            throw new ManifestResolutionException(kind.name() + " 来源记录主键非法");
        }
        return new RelationCandidate(kind, sourceRecordId, ownerKey, relationValue, targetMode, target);
    }

    private List<RelationCandidate> deduplicate(List<RelationCandidate> candidates) {
        Map<String, RelationCandidate> byOwner = new LinkedHashMap<>();
        for (RelationCandidate candidate : candidates) {
            RelationCandidate previous = byOwner.putIfAbsent(candidate.relationOwnerKey(), candidate);
            if (previous != null && !previous.equals(candidate)) {
                throw new ManifestResolutionException("同一业务关系存在冲突字段: " + candidate.kind()
                        + ":" + candidate.sourceRecordId());
            }
        }
        return List.copyOf(byOwner.values());
    }

    private ResolvedFiles resolveFiles(List<RelationCandidate> candidates, boolean forUpdate) {
        List<String> ids = candidates.stream().filter(item -> item.targetMode() == TargetMode.FILE_ID)
                .map(RelationCandidate::target).filter(FormalOrderAssetManifestResolver::hasText)
                .peek(FormalOrderAssetManifestResolver::validateFileId).distinct().toList();
        List<FileDetail> byIdRows = ids.isEmpty() ? List.of() : requireList(forUpdate
                ? fileMapper.selectIncludingDeletedBatchForUpdate(ids)
                : fileMapper.selectIncludingDeletedBatch(ids), "文件ID批量匹配");
        Map<String, FileDetail> byId = byIdRows.stream().collect(java.util.stream.Collectors.toMap(
                FileDetail::getId, item -> item, (left, right) -> left, LinkedHashMap::new));
        List<String> urls = candidates.stream().filter(item -> item.targetMode() == TargetMode.URL)
                .map(RelationCandidate::target).filter(FormalOrderAssetManifestResolver::hasText).distinct().toList();
        List<FileDetail> byUrlRows = urls.isEmpty() ? List.of() : requireList(fileMapper.selectList(lock(
                new LambdaQueryWrapper<FileDetail>().in(FileDetail::getUrl, urls)
                        .eq(FileDetail::getIsDeleted, 0), forUpdate)), "URL文件批量匹配");
        Map<String, List<FileDetail>> byUrl = byUrlRows.stream().collect(
                java.util.stream.Collectors.groupingBy(FileDetail::getUrl, LinkedHashMap::new,
                        java.util.stream.Collectors.toList()));
        return new ResolvedFiles(byId, byUrl);
    }

    private void resolveCandidate(RelationCandidate candidate, List<ManifestAsset> assets,
                                  List<RelationGap> gaps, ResolvedFiles resolved) {
        if (candidate.targetMode() == TargetMode.FILE_ID) {
            resolveFileCandidate(candidate, assets, gaps, resolved.byId());
        } else {
            resolveUrlCandidate(candidate, assets, gaps, resolved.byUrl());
        }
    }

    private void resolveFileCandidate(RelationCandidate candidate, List<ManifestAsset> assets,
                                      List<RelationGap> gaps, Map<String, FileDetail> byId) {
        if (!hasText(candidate.target())) {
            gaps.add(gap(candidate, null, "FILE_ID_MISSING", "关系记录缺少文件 ID"));
            return;
        }
        validateFileId(candidate.target());
        FileDetail detail = byId.get(candidate.target());
        if (detail == null) {
            gaps.add(gap(candidate, candidate.target(), "FILE_RECORD_NOT_FOUND",
                    "订单文件不存在: " + candidate.target()));
            return;
        }
        if (!candidate.target().equals(detail.getId())) {
            throw new ManifestResolutionException("文件查询返回了不一致的文件 ID: " + candidate.target());
        }
        if (detail.getIsDeleted() != null && detail.getIsDeleted() != 0) {
            gaps.add(gap(candidate, detail.getId(), "FILE_RECORD_DELETED",
                    "订单文件已删除: " + detail.getId()));
            return;
        }
        resolveFileMetadata(candidate, detail, assets, gaps);
    }

    private void resolveUrlCandidate(RelationCandidate candidate, List<ManifestAsset> assets,
                                     List<RelationGap> gaps, Map<String, List<FileDetail>> byUrl) {
        List<FileDetail> matches = byUrl.getOrDefault(candidate.target(), List.of());
        if (matches.isEmpty()) {
            gaps.add(gap(candidate, null, "URL_TARGET_NOT_FOUND", "URL 未匹配到文件记录"));
            return;
        }
        if (matches.size() > 1) {
            gaps.add(gap(candidate, null, "URL_TARGET_AMBIGUOUS", "URL 匹配到多个文件记录"));
            return;
        }
        FileDetail detail = matches.getFirst();
        if (detail == null || !hasText(detail.getId())) {
            throw new ManifestResolutionException("URL 匹配结果缺少稳定文件 ID");
        }
        validateFileId(detail.getId());
        resolveFileMetadata(candidate, detail, assets, gaps);
    }

    private record ResolvedFiles(Map<String, FileDetail> byId, Map<String, List<FileDetail>> byUrl) { }

    private void resolveFileMetadata(RelationCandidate candidate, FileDetail detail,
                                     List<ManifestAsset> assets, List<RelationGap> gaps) {
        if (detail.getSize() == null || detail.getSize() < 0) {
            gaps.add(gap(candidate, detail.getId(), "FILE_SIZE_MISSING", "文件大小缺失: " + detail.getId()));
            return;
        }
        String objectKey = objectKey(detail);
        if (!hasText(objectKey)) {
            gaps.add(gap(candidate, detail.getId(), "OBJECT_KEY_MISSING", "文件对象定位缺失: " + detail.getId()));
            return;
        }
        String originalFilename = hasText(detail.getOriginalFilename())
                ? detail.getOriginalFilename() : detail.getFilename();
        if (!hasText(originalFilename)) {
            gaps.add(gap(candidate, detail.getId(), "ORIGINAL_FILENAME_MISSING",
                    "文件原始名称缺失: " + detail.getId()));
            return;
        }

        String relationHash = RelationshipStateHasher.relationHash(candidate.kind().name(),
                candidate.sourceRecordId(), candidate.relationValue(), detail.getId());
        Map<String, Object> relation = new LinkedHashMap<>();
        relation.put("relationKind", candidate.kind().name());
        relation.put("sourceRecordId", candidate.sourceRecordId());
        relation.put("relationOwnerKey", candidate.relationOwnerKey());
        relation.put("relationValue", candidate.relationValue());
        relation.put("relationVersion", RelationshipStateHasher.formatRelationVersion(
                detail.getUpdateTime() != null ? detail.getUpdateTime() : detail.getCreateTime()));
        relation.put("relationHash", relationHash);
        relation.put("originalFileId", detail.getId());
        relation.put("originalUrl", hasText(detail.getUrl()) ? detail.getUrl() : objectKey);
        assets.add(new ManifestAsset(detail.getId(), "file", objectKey, originalFilename,
                sha256FromHashInfo(detail.getHashInfo()), detail.getSize(), List.of(relation)));
    }

    private RelationGap gap(RelationCandidate candidate, String originalFileId,
                            String reasonCode, String reason) {
        String relationHash = RelationshipStateHasher.relationHash(candidate.kind().name(),
                candidate.sourceRecordId(), candidate.relationValue(), originalFileId);
        return new RelationGap(candidate.kind().name(), candidate.sourceRecordId(),
                candidate.relationOwnerKey(), candidate.relationValue(), originalFileId,
                reasonCode, sanitizeReason(reason), relationHash);
    }

    private static void validateFileId(String fileId) {
        try {
            RelationshipStateHasher.relationHash("ORDER_FILE", "0", null, fileId);
        } catch (IllegalArgumentException ex) {
            throw new ManifestResolutionException("文件 ID 不是规范无符号十进制字符串: " + fileId);
        }
    }

    private static <T> List<T> requireList(List<T> values, String source) {
        if (values == null) {
            throw new ManifestResolutionException(source + " 查询返回空结果");
        }
        return values;
    }

    private static <T> LambdaQueryWrapper<T> active(Class<T> ignored) {
        return new LambdaQueryWrapper<>();
    }

    private static <T> LambdaQueryWrapper<T> lock(LambdaQueryWrapper<T> query, boolean forUpdate) {
        return forUpdate ? query.last("FOR UPDATE") : query;
    }

    private static String objectKey(FileDetail detail) {
        String key = String.join("", text(detail.getBasePath()), text(detail.getPath()), text(detail.getFilename()))
                .replace('\\', '/');
        while (key.startsWith("/")) {
            key = key.substring(1);
        }
        return hasText(key) ? key : detail.getUrl();
    }

    private static String sha256FromHashInfo(String hashInfo) {
        if (!hasText(hashInfo)) {
            return null;
        }
        Matcher matcher = SHA256_PATTERN.matcher(hashInfo);
        return matcher.find() ? matcher.group(1).toLowerCase() : null;
    }

    private static String sanitizeReason(String reason) {
        String safe = reason == null ? "" : reason.replace('\r', ' ').replace('\n', ' ');
        return safe.length() <= 500 ? safe : safe.substring(0, 500);
    }

    private static String safeMessage(RuntimeException ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : sanitizeReason(message);
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private enum TargetMode { FILE_ID, URL }

    private enum RelationKind {
        ORDER_FILE,
        DESIGN_PACKAGE,
        DESIGN_PACKAGE_FILE,
        DESIGN_SCREENSHOT,
        DESIGN_MODEL,
        DESIGN_INSTRUCTION_TEMPLATE,
        DESIGN_INSTRUCTION_REVISED,
        DESIGN_DRAWING_TEMPLATE,
        DESIGN_DRAWING_QR,
        DESIGN_DRAWING_REVISED,
        PROCESSING_APPLICATION_DOCUMENT,
        FLOW_CARD
    }

    private record RelationCandidate(RelationKind kind, String sourceRecordId, String relationOwnerKey,
                                     String relationValue, TargetMode targetMode, String target) {
    }
}
