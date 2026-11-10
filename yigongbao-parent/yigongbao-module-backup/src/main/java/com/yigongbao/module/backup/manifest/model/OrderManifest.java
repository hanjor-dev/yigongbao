package com.yigongbao.module.backup.manifest.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collections;

/** 可重复生成、可确认的订单业务快照和文件清单。 */
public record OrderManifest(
        long schemaVersion,
        long orderId,
        String revision,
        Instant generatedAt,
        Map<String, Object> order,
        Map<String, Object> orderDisplay,
        List<ManifestAsset> assets,
        String canonicalJson,
        String identityDigest,
        BackupCompleteness backupCompleteness,
        List<RelationGap> relationGaps,
        int relationGapCount,
        String relationGapHash,
        String relationshipStateHash
) {
    public OrderManifest {
        order = Collections.unmodifiableMap(new LinkedHashMap<>(order == null ? Map.of() : order));
        orderDisplay = Collections.unmodifiableMap(new LinkedHashMap<>(
                orderDisplay == null ? Map.of() : orderDisplay));
        assets = List.copyOf(assets == null ? List.of() : assets);
        backupCompleteness = backupCompleteness == null ? BackupCompleteness.COMPLETE : backupCompleteness;
        relationGaps = List.copyOf(relationGaps == null ? List.of() : relationGaps);
        if (relationGapCount < 0 || relationGapCount != relationGaps.size()) {
            throw new IllegalArgumentException("关系缺口数量与明细不一致");
        }
    }

    /** 兼容 v1 调用方；不补造 relationship-state-v1 摘要。 */
    public OrderManifest(long schemaVersion, long orderId, String revision, Instant generatedAt,
                         Map<String, Object> order, Map<String, Object> orderDisplay,
                         List<ManifestAsset> assets, String canonicalJson, String identityDigest) {
        this(schemaVersion, orderId, revision, generatedAt, order, orderDisplay, assets,
                canonicalJson, identityDigest, BackupCompleteness.COMPLETE, List.of(), 0, null, null);
    }

    /** 兼容旧测试及调用方；旧构造方式以原始订单同时作为展示快照。 */
    public OrderManifest(long schemaVersion, long orderId, String revision, Instant generatedAt,
                         Map<String, Object> order, List<ManifestAsset> assets,
                         String canonicalJson, String identityDigest) {
        this(schemaVersion, orderId, revision, generatedAt, order, order, assets, canonicalJson, identityDigest);
    }
}
