package com.yigongbao.module.backup.manifest;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.module.backup.common.BackupLogFormatter;
import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.manifest.model.BackupCompleteness;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.ManifestConfirmation;
import com.yigongbao.module.backup.manifest.model.OrderAssetResolution;
import com.yigongbao.module.backup.manifest.model.OrderManifest;
import com.yigongbao.module.backup.manifest.model.RelationGap;
import com.yigongbao.module.backup.receipt.entity.OrderBackupReceiptEntity;
import com.yigongbao.module.backup.receipt.mapper.OrderBackupReceiptMapper;
import com.yigongbao.module.order.service.OrderMainService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** v2 订单清单实现：严格和降级模式共享规范化、摘要与确认逻辑。 */
@Service
@Slf4j
public class OrderManifestServiceImpl implements OrderManifestService {
    private static final long SCHEMA_VERSION = 2L;
    private static final Duration READ_ONLY_TTL = Duration.ofMinutes(5);

    private final OrderMainService orderService;
    private final List<ManifestAssetResolver> resolvers;
    private final ObjectMapper canonicalMapper;
    private final OrderBackupReceiptMapper receiptMapper;

    @Autowired
    public OrderManifestServiceImpl(OrderMainService orderService,
                                    List<ManifestAssetResolver> resolvers,
                                    ObjectMapper objectMapper,
                                    OrderBackupReceiptMapper receiptMapper) {
        this.orderService = orderService;
        this.resolvers = resolvers == null ? List.of() : List.copyOf(resolvers);
        this.receiptMapper = receiptMapper;
        this.canonicalMapper = objectMapper.copy()
                .registerModule(new JavaTimeModule())
                .setSerializationInclusion(JsonInclude.Include.ALWAYS)
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    }

    /** 兼容轻量单元测试；生产环境始终使用带凭证映射器的构造器。 */
    public OrderManifestServiceImpl(OrderMainService orderService,
                                    List<ManifestAssetResolver> resolvers,
                                    ObjectMapper objectMapper) {
        this(orderService, resolvers, objectMapper, null);
    }

    @Override
    @Transactional(readOnly = true)
    public OrderManifest createManifest(Long orderId) {
        return buildManifest(orderId, false, false, false);
    }

    @Override
    @Transactional(readOnly = true)
    public OrderManifest createDegradedManifest(Long orderId) {
        assertNoTerminalReceipt(orderId);
        return buildManifest(orderId, true, true, false);
    }

    @Override
    @Transactional(readOnly = true)
    public OrderManifest createRelationshipState(Long orderId) {
        return buildManifest(orderId, true, false, false);
    }

    @Override
    @Transactional(readOnly = true)
    public OrderManifest createRelationshipStateForUpdate(Long orderId) {
        return buildManifest(orderId, true, false, true);
    }

    @Override
    @Transactional(readOnly = true)
    public ManifestConfirmation confirmManifest(Long orderId, String revision, String identityDigest) {
        if (revision == null || identityDigest == null) {
            throw new ManifestResolutionException(BackupErrorCode.MANIFEST_CHANGED, "清单确认摘要不能为空");
        }
        OrderManifest manifest = createManifest(orderId);
        if (!same(manifest.revision(), revision) || !same(manifest.identityDigest(), identityDigest)) {
            throw new ManifestResolutionException(BackupErrorCode.MANIFEST_CHANGED,
                    "订单清单或文件关系在下载确认前已发生变化");
        }
        return new ManifestConfirmation(orderId, revision, identityDigest, Instant.now().plus(READ_ONLY_TTL));
    }

    @Override
    @Transactional(readOnly = true)
    public ManifestConfirmation confirmDegradedManifest(Long orderId, String revision,
                                                        String relationshipStateHash) {
        if (revision == null || relationshipStateHash == null) {
            throw new ManifestResolutionException(BackupErrorCode.MANIFEST_CHANGED, "降级清单确认摘要不能为空");
        }
        assertNoTerminalReceipt(orderId);
        // 确认阶段允许重新计算出零缺口，用 MANIFEST_CHANGED 表达“缺口已修复”，而不是误报可再次降级。
        OrderManifest manifest = buildManifest(orderId, true, false, false);
        if (!same(manifest.revision(), revision)
                || !same(manifest.relationshipStateHash(), relationshipStateHash)) {
            throw new ManifestResolutionException(BackupErrorCode.MANIFEST_CHANGED,
                    "降级清单关系状态在下载确认前已发生变化");
        }
        return new ManifestConfirmation(orderId, revision, relationshipStateHash,
                Instant.now().plus(READ_ONLY_TTL));
    }

    private OrderManifest buildManifest(Long orderId, boolean degraded, boolean requireGap, boolean forUpdate) {
        if (orderId == null) {
            throw new ManifestResolutionException("订单 ID 不能为空");
        }
        long startedAt = System.nanoTime();
        log.info("订单备份清单生成开始｜订单ID={}｜模式={}｜资产解析器数量={}",
                orderId, degraded ? "DEGRADED" : "STRICT", resolvers.size());
        OrderMainEntity order = orderService.getById(orderId);
        assertEligible(order);
        if (resolvers.isEmpty()) {
            throw new ManifestResolutionException("未注册订单资产解析器");
        }
        Map<String, Object> orderSnapshot = snapshotAllBusinessFields(order);
        Map<String, Object> orderDisplaySnapshot = snapshotOrderDisplay(order);
        ResolutionAggregate aggregate = resolve(order, degraded, forUpdate);
        if (degraded && requireGap && aggregate.gaps().isEmpty()) {
            throw new ManifestResolutionException(BackupErrorCode.RELATION_GAPS_RESOLVED,
                    "当前订单关系已完整，不允许创建降级备份");
        }
        RelationshipStateHasher.StateDigests state = RelationshipStateHasher.summarize(
                aggregate.assets(), aggregate.gaps());
        BackupCompleteness completeness = degraded && !aggregate.gaps().isEmpty()
                ? BackupCompleteness.INCOMPLETE : BackupCompleteness.COMPLETE;
        String canonicalJson = canonicalJson(orderId, orderSnapshot, orderDisplaySnapshot,
                aggregate.assets(), aggregate.gaps(), completeness, state);
        String revision = sha256(canonicalJson);
        OrderManifest result = new OrderManifest(SCHEMA_VERSION, orderId, revision, Instant.now(),
                orderSnapshot, orderDisplaySnapshot, aggregate.assets(), canonicalJson,
                relationIdentityDigest(aggregate.assets()), completeness, aggregate.gaps(),
                aggregate.gaps().size(), state.relationGapHash(), state.relationshipStateHash());
        long totalBytes = aggregate.assets().stream().mapToLong(ManifestAsset::size).sum();
        log.info("订单备份清单生成完成｜订单ID={}｜模式={}｜文件数量={}｜缺口数量={}｜文件总容量={}｜清单版本={}｜执行耗时={}",
                orderId, degraded ? "DEGRADED" : "STRICT", aggregate.assets().size(), aggregate.gaps().size(),
                BackupLogFormatter.bytes(totalBytes), BackupLogFormatter.shortHash(revision),
                BackupLogFormatter.duration((System.nanoTime() - startedAt) / 1_000_000L));
        return result;
    }

    private ResolutionAggregate resolve(OrderMainEntity order, boolean degraded, boolean forUpdate) {
        Map<String, ManifestAsset> assets = new LinkedHashMap<>();
        Map<String, RelationGap> gaps = new LinkedHashMap<>();
        for (ManifestAssetResolver resolver : resolvers) {
            long resolverStartedAt = System.nanoTime();
            OrderAssetResolution resolution;
            resolution = degraded
                    ? (forUpdate ? resolver.resolveWithGapsForUpdate(order) : resolver.resolveWithGaps(order))
                    : new OrderAssetResolution(resolver.resolve(order), List.of());
            if (resolution == null) {
                throw new ManifestResolutionException("资产解析器返回空结果: " + resolver.assetType());
            }
            for (ManifestAsset asset : resolution.assets()) {
                mergeAsset(assets, asset, resolver.assetType());
            }
            for (RelationGap gap : resolution.relationGaps()) {
                RelationGap previous = gaps.putIfAbsent(gap.relationOwnerKey(), gap);
                if (previous != null && !previous.equals(gap)) {
                    throw new ManifestResolutionException("同一关系存在冲突缺口: " + gap.relationOwnerKey());
                }
            }
            long bytes = resolution.assets().stream().mapToLong(ManifestAsset::size).sum();
            log.info("资产解析完成｜订单ID={}｜资产类型={}｜文件数量={}｜缺口数量={}｜文件容量={}｜执行耗时={}",
                    order.getId(), resolver.assetType(), resolution.assets().size(), resolution.relationGaps().size(),
                    BackupLogFormatter.bytes(bytes),
                    BackupLogFormatter.duration((System.nanoTime() - resolverStartedAt) / 1_000_000L));
        }
        List<ManifestAsset> sortedAssets = new ArrayList<>(assets.values());
        sortedAssets.sort(Comparator.comparing(ManifestAsset::assetId));
        List<RelationGap> sortedGaps = new ArrayList<>(gaps.values());
        sortedGaps.sort(Comparator.comparing(RelationGap::relationKind)
                .thenComparing(RelationGap::sourceRecordId)
                .thenComparing(RelationGap::relationHash));
        return new ResolutionAggregate(List.copyOf(sortedAssets), List.copyOf(sortedGaps));
    }

    private void mergeAsset(Map<String, ManifestAsset> deduplicated, ManifestAsset asset, String assetType) {
        if (asset == null) {
            throw new ManifestResolutionException("资产解析器返回空资产: " + assetType);
        }
        ManifestAsset previous = deduplicated.get(asset.assetId());
        if (previous == null) {
            deduplicated.put(asset.assetId(), asset);
        } else if (!previous.objectKey().equals(asset.objectKey())
                || !previous.assetType().equals(asset.assetType())
                || !Objects.equals(previous.originalFilename(), asset.originalFilename())
                || !Objects.equals(previous.contentSha256(), asset.contentSha256())
                || previous.size() != asset.size()) {
            throw new ManifestResolutionException("同一资产存在冲突关系: " + asset.assetId());
        } else {
            java.util.LinkedHashSet<Map<String, Object>> relations =
                    new java.util.LinkedHashSet<>(previous.relations());
            relations.addAll(asset.relations());
            deduplicated.put(asset.assetId(), new ManifestAsset(previous.assetId(), previous.assetType(),
                    previous.objectKey(), previous.originalFilename(), previous.contentSha256(), previous.size(),
                    new ArrayList<>(relations)));
        }
    }

    private void assertNoTerminalReceipt(Long orderId) {
        if (orderId == null) {
            throw new ManifestResolutionException("订单 ID 不能为空");
        }
        if (receiptMapper == null) {
            return;
        }
        OrderBackupReceiptEntity active = receiptMapper.selectCurrentActive(orderId);
        if (active != null) {
            throw new ManifestResolutionException(BackupErrorCode.STATE_CONFLICT,
                    "订单已有有效完整或降级备份凭证");
        }
    }

    private void assertEligible(OrderMainEntity order) {
        if (order == null || (order.getIsDeleted() != null && order.getIsDeleted() == 1)
                || FlowStatusEnum.DRAFT.getValue().equals(order.getStatus())
                || FlowStatusEnum.CANCELLED.getValue().equals(order.getStatus())) {
            throw new ManifestResolutionException(BackupErrorCode.ORDER_NOT_ELIGIBLE,
                    "订单不是可备份的正式订单");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> snapshotAllBusinessFields(OrderMainEntity order) {
        return new LinkedHashMap<>(canonicalMapper.convertValue(order, Map.class));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> snapshotOrderDisplay(OrderMainEntity order) {
        return new LinkedHashMap<>(canonicalMapper.convertValue(
                orderService.buildOrderListSnapshot(order), Map.class));
    }

    private String canonicalJson(Long orderId, Map<String, Object> order,
                                 Map<String, Object> orderDisplay, List<ManifestAsset> assets,
                                 List<RelationGap> gaps, BackupCompleteness completeness,
                                 RelationshipStateHasher.StateDigests state) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("assets", assets);
        payload.put("backupCompleteness", completeness.name());
        payload.put("manifestSchemaVersion", SCHEMA_VERSION);
        payload.put("order", order);
        payload.put("orderDisplay", orderDisplay);
        payload.put("orderId", orderId);
        payload.put("relationGapCount", gaps.size());
        payload.put("relationGapHash", state.relationGapHash());
        payload.put("relationGaps", gaps);
        payload.put("relationshipStateHash", state.relationshipStateHash());
        try {
            return canonicalMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new ManifestResolutionException("清单规范化失败");
        }
    }

    /** 保留 v1 的成功资产关系摘要，供旧客户端继续确认严格清单。 */
    private String relationIdentityDigest(List<ManifestAsset> assets) {
        List<Map<String, Object>> identities = assets.stream().map(asset -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("assetIdentity", asset.assetId());
            value.put("relations", asset.relations());
            return value;
        }).toList();
        try {
            return sha256(canonicalMapper.writeValueAsString(identities));
        } catch (JsonProcessingException ex) {
            throw new ManifestResolutionException("文件关系摘要生成失败");
        }
    }

    private static boolean same(String left, String right) {
        return left != null && right != null && MessageDigest.isEqual(
                left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 不支持 SHA-256", ex);
        }
    }

    private record ResolutionAggregate(List<ManifestAsset> assets, List<RelationGap> gaps) {
    }
}
