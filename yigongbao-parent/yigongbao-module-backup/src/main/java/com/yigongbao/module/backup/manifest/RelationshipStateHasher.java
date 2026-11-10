package com.yigongbao.module.backup.manifest;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.RelationGap;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** relationship-state-v1 的唯一规范编码和摘要实现。 */
public final class RelationshipStateHasher {
    public static final String SCHEMA_VERSION = "relationship-state-v1";

    private static final byte[] OWNER_PREFIX = "relation-owner-v1".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] RELATION_PREFIX = "relation-v1".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern UNSIGNED_DECIMAL = Pattern.compile("0|[1-9][0-9]*");
    private static final DateTimeFormatter RELATION_VERSION_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSSSS");
    private static final Comparator<String> NULLABLE_TEXT = Comparator.nullsFirst(Comparator.naturalOrder());
    private static final ObjectMapper CANONICAL_MAPPER = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.ALWAYS)
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private RelationshipStateHasher() {
    }

    public static String relationOwnerKey(String relationKind, String sourceRecordId) {
        requireText(relationKind, "relationKind");
        requireUnsignedDecimal(sourceRecordId, "sourceRecordId");
        return digestEncoded(OWNER_PREFIX, relationKind, sourceRecordId);
    }

    public static String relationHash(String relationKind, String sourceRecordId,
                                      String relationValue, String originalFileId) {
        requireText(relationKind, "relationKind");
        requireUnsignedDecimal(sourceRecordId, "sourceRecordId");
        if (originalFileId != null) {
            requireUnsignedDecimal(originalFileId, "originalFileId");
        }
        return digestEncoded(RELATION_PREFIX, relationKind, sourceRecordId, relationValue, originalFileId);
    }

    public static String formatRelationVersion(LocalDateTime value) {
        return value == null ? "0" : RELATION_VERSION_FORMAT.format(value);
    }

    public static StateDigests summarize(List<ManifestAsset> assets, List<RelationGap> gaps) {
        List<Map<String, Object>> resolvedRelations = resolvedProjection(assets);
        List<Map<String, Object>> relationGaps = gapProjection(gaps);
        String canonicalGaps = canonicalJson(relationGaps);

        Map<String, Object> state = new LinkedHashMap<>();
        state.put("schemaVersion", SCHEMA_VERSION);
        state.put("resolvedRelations", resolvedRelations);
        state.put("relationGaps", relationGaps);
        String canonicalState = canonicalJson(state);
        return new StateDigests(sha256(canonicalGaps), sha256(canonicalState), canonicalGaps, canonicalState);
    }

    private static List<Map<String, Object>> resolvedProjection(List<ManifestAsset> assets) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (ManifestAsset asset : assets == null ? List.<ManifestAsset>of() : assets) {
            if (asset == null) {
                throw new IllegalArgumentException("assets 不能包含 null");
            }
            requireUnsignedDecimal(asset.assetId(), "assetIdentity");
            for (Map<String, Object> source : asset.relations()) {
                String relationKind = string(source, "relationKind", false);
                String sourceRecordId = string(source, "sourceRecordId", false);
                String relationOwnerKey = string(source, "relationOwnerKey", false);
                String relationValue = string(source, "relationValue", true);
                String originalFileId = string(source, "originalFileId", true);
                String relationVersion = string(source, "relationVersion", false);
                String relationHash = string(source, "relationHash", false);
                requireUnsignedDecimal(sourceRecordId, "sourceRecordId");
                if (originalFileId != null) {
                    requireUnsignedDecimal(originalFileId, "originalFileId");
                }

                Map<String, Object> projection = new LinkedHashMap<>();
                projection.put("assetIdentity", asset.assetId());
                projection.put("relationKind", relationKind);
                projection.put("sourceRecordId", sourceRecordId);
                projection.put("relationOwnerKey", relationOwnerKey);
                projection.put("relationValue", relationValue);
                projection.put("originalFileId", originalFileId);
                projection.put("relationVersion", relationVersion);
                projection.put("relationHash", relationHash);
                result.add(projection);
            }
        }
        result.sort(Comparator
                .comparing((Map<String, Object> item) -> (String) item.get("assetIdentity"), NULLABLE_TEXT)
                .thenComparing(item -> (String) item.get("relationKind"), NULLABLE_TEXT)
                .thenComparing(item -> (String) item.get("sourceRecordId"), NULLABLE_TEXT)
                .thenComparing(item -> (String) item.get("originalFileId"), NULLABLE_TEXT)
                .thenComparing(item -> (String) item.get("relationHash"), NULLABLE_TEXT));
        return List.copyOf(result);
    }

    private static List<Map<String, Object>> gapProjection(List<RelationGap> gaps) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (RelationGap gap : gaps == null ? List.<RelationGap>of() : gaps) {
            if (gap == null) {
                throw new IllegalArgumentException("relationGaps 不能包含 null");
            }
            Map<String, Object> projection = new LinkedHashMap<>();
            projection.put("relationKind", gap.relationKind());
            projection.put("sourceRecordId", gap.sourceRecordId());
            projection.put("relationOwnerKey", gap.relationOwnerKey());
            projection.put("relationValue", gap.relationValue());
            projection.put("originalFileId", gap.originalFileId());
            projection.put("reasonCode", gap.reasonCode());
            projection.put("relationHash", gap.relationHash());
            result.add(projection);
        }
        result.sort(Comparator
                .comparing((Map<String, Object> item) -> (String) item.get("relationKind"), NULLABLE_TEXT)
                .thenComparing(item -> (String) item.get("sourceRecordId"), NULLABLE_TEXT)
                .thenComparing(item -> (String) item.get("originalFileId"), NULLABLE_TEXT)
                .thenComparing(item -> (String) item.get("reasonCode"), NULLABLE_TEXT)
                .thenComparing(item -> (String) item.get("relationHash"), NULLABLE_TEXT));
        return List.copyOf(result);
    }

    private static String string(Map<String, Object> source, String field, boolean nullable) {
        if (!source.containsKey(field)) {
            if (nullable) {
                return null;
            }
            throw new IllegalArgumentException(field + " 不能为空");
        }
        Object value = source.get(field);
        if (value == null && nullable) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(field + " 必须是字符串或 null");
        }
        if (!nullable) {
            requireText(text, field);
        }
        return text;
    }

    private static String digestEncoded(byte[] prefix, String... fields) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            buffer.write(prefix);
            try (DataOutputStream output = new DataOutputStream(buffer)) {
                for (String field : fields) {
                    if (field == null) {
                        output.writeInt(-1);
                    } else {
                        byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                        output.writeInt(bytes.length);
                        output.write(bytes);
                    }
                }
            }
            return sha256(buffer.toByteArray());
        } catch (IOException ex) {
            throw new IllegalStateException("关系摘要编码失败", ex);
        }
    }

    private static String canonicalJson(Object value) {
        try {
            return CANONICAL_MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("关系状态规范化失败", ex);
        }
    }

    private static String sha256(String value) {
        return sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256(byte[] value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value);
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 不支持 SHA-256", ex);
        }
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

    public record StateDigests(
            String relationGapHash,
            String relationshipStateHash,
            String canonicalRelationGapsJson,
            String canonicalRelationshipStateJson
    ) {
    }
}
