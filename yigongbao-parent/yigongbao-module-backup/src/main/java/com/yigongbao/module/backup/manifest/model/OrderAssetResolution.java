package com.yigongbao.module.backup.manifest.model;

import java.util.List;

/** 一次关系枚举的真实资产与缺口结果。 */
public record OrderAssetResolution(List<ManifestAsset> assets, List<RelationGap> relationGaps) {
    public OrderAssetResolution {
        assets = List.copyOf(assets == null ? List.of() : assets);
        relationGaps = List.copyOf(relationGaps == null ? List.of() : relationGaps);
    }
}
