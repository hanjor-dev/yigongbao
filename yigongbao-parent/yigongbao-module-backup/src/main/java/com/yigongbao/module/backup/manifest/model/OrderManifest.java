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
        String identityDigest
) {
    public OrderManifest {
        order = Collections.unmodifiableMap(new LinkedHashMap<>(order == null ? Map.of() : order));
        orderDisplay = Collections.unmodifiableMap(new LinkedHashMap<>(
                orderDisplay == null ? Map.of() : orderDisplay));
        assets = List.copyOf(assets == null ? List.of() : assets);
    }

    /** 兼容旧测试及调用方；旧构造方式以原始订单同时作为展示快照。 */
    public OrderManifest(long schemaVersion, long orderId, String revision, Instant generatedAt,
                         Map<String, Object> order, List<ManifestAsset> assets,
                         String canonicalJson, String identityDigest) {
        this(schemaVersion, orderId, revision, generatedAt, order, order, assets, canonicalJson, identityDigest);
    }
}
