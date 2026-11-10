package com.yigongbao.module.backup.manifest.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

/** 订单清单中的单个文件资产及其业务关联。 */
public record ManifestAsset(
        String assetId,
        String assetType,
        String objectKey,
        String originalFilename,
        String contentSha256,
        long size,
        List<Map<String, Object>> relations
) {
    /** 兼容单关系 resolver；同一对象的多条业务关系由服务聚合到 relations。 */
    public ManifestAsset(String assetId, String assetType, String objectKey, String contentSha256,
                         long size, Map<String, Object> relation) {
        this(assetId, assetType, objectKey, null, contentSha256, size,
                relation == null ? List.of() : List.of(Map.copyOf(relation)));
    }

    /** 兼容旧版多关系 resolver；文件名未知时保持 null。 */
    public ManifestAsset(String assetId, String assetType, String objectKey, String contentSha256,
                         long size, List<Map<String, Object>> relations) {
        this(assetId, assetType, objectKey, null, contentSha256, size, relations);
    }

    public ManifestAsset {
        if (assetId == null || assetId.isBlank() || assetType == null || assetType.isBlank()
                || objectKey == null || objectKey.isBlank()) {
            throw new IllegalArgumentException("清单资产标识、类型和对象键不能为空");
        }
        if (size < 0) {
            throw new IllegalArgumentException("清单资产大小不能为负数");
        }
        relations = relations == null ? List.of() : relations.stream()
                .map(item -> item == null ? Map.<String, Object>of()
                        : Collections.unmodifiableMap(new LinkedHashMap<>(item)))
                .distinct()
                .toList();
    }
}
