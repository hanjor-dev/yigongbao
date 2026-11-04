package com.yigongbao.module.backup.manifest;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yigongbao.common.entity.OrderMainEntity;
import com.yigongbao.flow.enums.FlowStatusEnum;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.ManifestConfirmation;
import com.yigongbao.module.backup.manifest.model.OrderManifest;
import com.yigongbao.module.backup.common.BackupLogFormatter;
import com.yigongbao.module.order.service.OrderMainService;
import lombok.extern.slf4j.Slf4j;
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

/** 默认清单实现：全字段订单快照、typed resolver 聚合和确定性 JCS 风格摘要。 */
@Service
@Slf4j
public class OrderManifestServiceImpl implements OrderManifestService {

    private static final long SCHEMA_VERSION = 1L;
    private static final Duration READ_ONLY_TTL = Duration.ofMinutes(5);

    private final OrderMainService orderService;
    private final List<ManifestAssetResolver> resolvers;
    private final ObjectMapper canonicalMapper;

    public OrderManifestServiceImpl(OrderMainService orderService,
                                    List<ManifestAssetResolver> resolvers,
                                    ObjectMapper objectMapper) {
        this.orderService = orderService;
        this.resolvers = resolvers == null ? List.of() : List.copyOf(resolvers);
        this.canonicalMapper = objectMapper.copy()
                .registerModule(new JavaTimeModule())
                .setSerializationInclusion(JsonInclude.Include.ALWAYS)
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    }

    @Override
    @Transactional(readOnly = true)
    public OrderManifest createManifest(Long orderId) {
        if (orderId == null) {
            throw new ManifestResolutionException("订单 ID 不能为空");
        }
        long startedAt = System.nanoTime();
        log.info("订单备份清单生成开始｜订单ID={}｜资产解析器数量={}", orderId, resolvers.size());
        OrderMainEntity order = orderService.getById(orderId);
        assertEligible(order);
        if (resolvers.isEmpty()) {
            // 未注册任何资产解析器时不能生成“空文件清单”，否则会被误认为整单已备份成功。
            throw new ManifestResolutionException("未注册订单资产解析器");
        }
        Map<String, Object> orderSnapshot = snapshotAllBusinessFields(order);
        Map<String, Object> orderDisplaySnapshot = snapshotOrderDisplay(order);
        Map<String, ManifestAsset> deduplicated = new LinkedHashMap<>();
        for (ManifestAssetResolver resolver : resolvers) {
            long resolverStartedAt = System.nanoTime();
            List<ManifestAsset> resolved;
            try {
                resolved = resolver.resolve(order);
            } catch (ManifestResolutionException ex) {
                // 关系解析异常本身已包含具体关系类型和文件标识，不能再次包装成笼统的“file”。
                log.error("订单清单资产关系不完整｜订单ID={}｜资产类型={}｜原因={}",
                        orderId, resolver.assetType(), ex.getMessage(), ex);
                throw ex;
            } catch (RuntimeException ex) {
                log.error("订单清单资产解析失败｜订单ID={}｜资产类型={}｜异常类型={}｜异常原因={}",
                        orderId, resolver.assetType(), ex.getClass().getSimpleName(), ex.getMessage(), ex);
                throw new ManifestResolutionException("资产关系解析失败: " + resolver.assetType());
            }
            if (resolved == null) {
                throw new ManifestResolutionException("资产解析器返回空结果: " + resolver.assetType());
            }
            for (ManifestAsset asset : resolved) {
                if (asset == null) {
                    throw new ManifestResolutionException("资产解析器返回空资产: " + resolver.assetType());
                }
                ManifestAsset previous = deduplicated.get(asset.assetId());
                if (previous == null) {
                    deduplicated.put(asset.assetId(), asset);
                } else if (!previous.objectKey().equals(asset.objectKey())
                        || !previous.assetType().equals(asset.assetType())
                        || !java.util.Objects.equals(previous.originalFilename(), asset.originalFilename())
                        || !java.util.Objects.equals(previous.contentSha256(), asset.contentSha256())
                        || previous.size() != asset.size()) {
                    throw new ManifestResolutionException("同一资产存在冲突关系: " + asset.assetId());
                } else {
                    java.util.LinkedHashSet<java.util.Map<String, Object>> relations =
                            new java.util.LinkedHashSet<>(previous.relations());
                    relations.addAll(asset.relations());
                    deduplicated.put(asset.assetId(), new ManifestAsset(previous.assetId(), previous.assetType(),
                            previous.objectKey(), previous.originalFilename(), previous.contentSha256(), previous.size(),
                            new java.util.ArrayList<>(relations)));
                }
            }
            long resolverBytes = resolved.stream().filter(java.util.Objects::nonNull)
                    .mapToLong(ManifestAsset::size).sum();
            log.info("资产解析完成｜订单ID={}｜资产类型={}｜文件数量={}｜文件容量={}｜执行耗时={}",
                    orderId, resolver.assetType(), resolved.size(), BackupLogFormatter.bytes(resolverBytes),
                    BackupLogFormatter.duration((System.nanoTime() - resolverStartedAt) / 1_000_000L));
        }
        List<ManifestAsset> assets = new ArrayList<>(deduplicated.values());
        assets.sort(Comparator.comparing(ManifestAsset::assetId));
        String canonicalJson = canonicalJson(orderId, orderSnapshot, orderDisplaySnapshot, assets);
        String digest = sha256(canonicalJson);
        OrderManifest result = new OrderManifest(SCHEMA_VERSION, orderId, digest, Instant.now(),
                orderSnapshot, orderDisplaySnapshot, assets, canonicalJson, relationIdentityDigest(assets));
        long totalBytes = assets.stream().mapToLong(ManifestAsset::size).sum();
        log.info("订单备份清单生成完成｜订单ID={}｜订单号={}｜文件数量={}｜文件总容量={}｜清单版本={}｜关系摘要={}｜执行耗时={}",
                orderId, order.getOrderCode(), assets.size(), BackupLogFormatter.bytes(totalBytes),
                BackupLogFormatter.shortHash(digest), BackupLogFormatter.shortHash(result.identityDigest()),
                BackupLogFormatter.duration((System.nanoTime() - startedAt) / 1_000_000L));
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public ManifestConfirmation confirmManifest(Long orderId, String revision, String identityDigest) {
        if (revision == null || identityDigest == null) throw new ManifestResolutionException("清单确认摘要不能为空");
        log.info("订单清单一致性确认开始｜订单ID={}｜请求清单版本={}｜请求关系摘要={}", orderId,
                BackupLogFormatter.shortHash(revision), BackupLogFormatter.shortHash(identityDigest));
        OrderManifest manifest = createManifest(orderId);
        if (!MessageDigest.isEqual(manifest.revision().getBytes(StandardCharsets.UTF_8),
                revision.getBytes(StandardCharsets.UTF_8))) {
            log.warn("订单清单一致性确认拒绝｜订单ID={}｜原因=清单版本已变化｜请求版本={}｜当前版本={}",
                    orderId, BackupLogFormatter.shortHash(revision), BackupLogFormatter.shortHash(manifest.revision()));
            throw new ManifestResolutionException("清单在下载确认前已发生变化");
        }
        if (!MessageDigest.isEqual(manifest.identityDigest().getBytes(StandardCharsets.UTF_8),
                identityDigest.getBytes(StandardCharsets.UTF_8))) {
            log.warn("订单清单一致性确认拒绝｜订单ID={}｜原因=文件关系已变化｜请求摘要={}｜当前摘要={}",
                    orderId, BackupLogFormatter.shortHash(identityDigest),
                    BackupLogFormatter.shortHash(manifest.identityDigest()));
            throw new ManifestResolutionException("订单文件关系在下载确认前已发生变化");
        }
        ManifestConfirmation confirmation = new ManifestConfirmation(orderId, revision, identityDigest,
                Instant.now().plus(READ_ONLY_TTL));
        log.info("订单清单一致性确认通过｜订单ID={}｜清单版本={}｜只读确认有效期至={}",
                orderId, BackupLogFormatter.shortHash(revision), confirmation.readOnlyUntil());
        return confirmation;
    }

    private void assertEligible(OrderMainEntity order) {
        if (order == null || (order.getIsDeleted() != null && order.getIsDeleted() == 1)
                || FlowStatusEnum.DRAFT.getValue().equals(order.getStatus())
                || FlowStatusEnum.CANCELLED.getValue().equals(order.getStatus())) {
            throw new ManifestResolutionException("订单不是可备份的正式订单");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> snapshotAllBusinessFields(OrderMainEntity order) {
        Map<String, Object> values = canonicalMapper.convertValue(order, Map.class);
        return new LinkedHashMap<>(values);
    }

    /** 将订单列表完整展示模型转换为稳定的清单快照。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> snapshotOrderDisplay(OrderMainEntity order) {
        Map<String, Object> values = canonicalMapper.convertValue(
                orderService.buildOrderListSnapshot(order), Map.class);
        return new LinkedHashMap<>(values);
    }

    private String canonicalJson(Long orderId, Map<String, Object> order,
                                 Map<String, Object> orderDisplay, List<ManifestAsset> assets) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("assets", assets);
        payload.put("order", order);
        payload.put("orderDisplay", orderDisplay);
        payload.put("orderId", orderId);
        payload.put("schemaVersion", SCHEMA_VERSION);
        try {
            return canonicalMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new ManifestResolutionException("清单规范化失败");
        }
    }

    /** 只覆盖资产身份与业务关系，用于独立识别关联关系漂移。 */
    private String relationIdentityDigest(List<ManifestAsset> assets) {
        List<Map<String, Object>> identities = assets.stream().map(asset -> {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("assetIdentity", asset.assetId());
            value.put("relations", asset.relations());
            return value;
        }).toList();
        try { return sha256(canonicalMapper.writeValueAsString(identities)); }
        catch (JsonProcessingException ex) { throw new ManifestResolutionException("文件关系摘要生成失败"); }
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte item : digest) {
                result.append(String.format("%02x", item));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 不支持 SHA-256", ex);
        }
    }
}
