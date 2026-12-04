package com.yigongbao.module.backup.manifest.model;

import java.util.regex.Pattern;

/** 无法解析为真实资产的稳定业务关系证据。 */
public record RelationGap(
        String relationKind,
        String sourceRecordId,
        String relationOwnerKey,
        String relationValue,
        String originalFileId,
        String reasonCode,
        String reason,
        String relationHash
) {
    private static final Pattern UNSIGNED_DECIMAL = Pattern.compile("0|[1-9][0-9]*");

    public RelationGap {
        requireText(relationKind, "relationKind");
        requireUnsignedDecimal(sourceRecordId, "sourceRecordId");
        requireText(relationOwnerKey, "relationOwnerKey");
        if (originalFileId != null) {
            requireUnsignedDecimal(originalFileId, "originalFileId");
        }
        requireText(reasonCode, "reasonCode");
        requireText(relationHash, "relationHash");
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
    }

    private static void requireUnsignedDecimal(String value, String field) {
        if (value == null || !UNSIGNED_DECIMAL.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " 必须是无前导零的无符号十进制字符串");
        }
    }
}
