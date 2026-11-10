package com.yigongbao.module.backup.restore;

import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.RelationGap;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** v2 恢复覆盖策略的关系拥有者转换矩阵。 */
final class RestoreRelationshipTransitionPolicy {
    private RestoreRelationshipTransitionPolicy() { }

    static void validateOverwrite(List<ManifestAsset> backupAssets, List<RelationGap> backupGaps,
                                  List<ManifestAsset> currentAssets, List<RelationGap> currentGaps) {
        Map<String, Resolved> backupResolved = resolved(backupAssets);
        Map<String, Resolved> currentResolved = resolved(currentAssets);
        Map<String, RelationGap> backupMissing = gaps(backupGaps);
        Map<String, RelationGap> currentMissing = gaps(currentGaps);

        for (Map.Entry<String, Resolved> item : backupResolved.entrySet()) {
            String owner = item.getKey();
            String backupFile = item.getValue().fileId();
            Resolved now = currentResolved.get(owner);
            if (now != null) {
                if (!backupFile.equals(now.fileId())) conflict("关系已改指其他文件", owner);
                continue;
            }
            RelationGap gap = currentMissing.get(owner);
            if (gap == null || !backupFile.equals(gap.originalFileId())) {
                conflict("关系已删除、转移或不再明确引用原文件", owner);
            }
        }
        for (String owner : backupMissing.keySet()) {
            // 缺口仍存在或已修复都保持当前状态；消失意味着关系删除、转移或改型。
            if (!currentMissing.containsKey(owner) && !currentResolved.containsKey(owner)) {
                conflict("备份缺口对应关系已删除、转移或改型", owner);
            }
        }
        // 当前新增关系不在备份集合中，覆盖恢复必须保留，不参与回写。
    }

    private static Map<String, Resolved> resolved(List<ManifestAsset> assets) {
        Map<String, Resolved> result = new LinkedHashMap<>();
        for (ManifestAsset asset : assets == null ? List.<ManifestAsset>of() : assets) {
            for (Map<String, Object> relation : asset.relations()) {
                String owner = text(relation.get("relationOwnerKey"));
                String file = text(relation.get("originalFileId"));
                if (owner == null || file == null) conflict("关系拥有者或文件标识缺失", owner);
                Resolved previous = result.putIfAbsent(owner, new Resolved(file));
                if (previous != null && !previous.fileId().equals(file)) conflict("同一关系拥有者存在多个文件", owner);
            }
        }
        return result;
    }

    private static Map<String, RelationGap> gaps(List<RelationGap> gaps) {
        Map<String, RelationGap> result = new LinkedHashMap<>();
        for (RelationGap gap : gaps == null ? List.<RelationGap>of() : gaps) {
            RelationGap previous = result.putIfAbsent(gap.relationOwnerKey(), gap);
            if (previous != null && !previous.equals(gap)) conflict("同一关系拥有者存在多个缺口", gap.relationOwnerKey());
        }
        return result;
    }

    private static String text(Object value) {
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value);
    }

    private static void conflict(String message, String owner) {
        throw new RestoreProtocolException(BackupErrorCode.RESTORE_CONFLICT,
                message + (owner == null ? "" : ": " + owner));
    }

    private record Resolved(String fileId) { }
}
