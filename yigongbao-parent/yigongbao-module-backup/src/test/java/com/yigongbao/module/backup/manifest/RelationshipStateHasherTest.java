package com.yigongbao.module.backup.manifest;

import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.RelationGap;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RelationshipStateHasherTest {

    private static final String GAP_OWNER = "833b2616036ac177e7cd4acc107c35fad3e7d2cfc91b43f767e1adfc5fe94918";
    private static final String GAP_RELATION = "7600c6ecaae9f218e11ad57ebde5435c0e1bfce319b4ad30713c3f66aeb0fbca";
    private static final String RESOLVED_OWNER = "55cd7a30b65df209c110650d9de99aebe1a0c89d5ca300e02a913036aae17ad6";
    private static final String RESOLVED_RELATION = "3f3ea034c8a751c8539c6cfe4c97ca2792cc0364e0cddce232429d071e09b22a";

    @Test
    void frozenRelationshipStateV1ProducesContractDigestsAndCanonicalJson() {
        assertThat(RelationshipStateHasher.relationOwnerKey("ORDER_FILE", "100")).isEqualTo(GAP_OWNER);
        assertThat(RelationshipStateHasher.relationHash("ORDER_FILE", "100", "10.1", "200"))
                .isEqualTo(GAP_RELATION);
        assertThat(RelationshipStateHasher.relationOwnerKey("ORDER_FILE", "101")).isEqualTo(RESOLVED_OWNER);
        assertThat(RelationshipStateHasher.relationHash("ORDER_FILE", "101", "10.2", "201"))
                .isEqualTo(RESOLVED_RELATION);

        RelationGap gap = new RelationGap("ORDER_FILE", "100", GAP_OWNER, "10.1", "200",
                "FILE_RECORD_NOT_FOUND", "订单文件不存在", GAP_RELATION);
        ManifestAsset asset = asset("201", relation("ORDER_FILE", "101", RESOLVED_OWNER,
                "10.2", "201", "2026-11-10T00:00:00.000000000", RESOLVED_RELATION));

        RelationshipStateHasher.StateDigests result = RelationshipStateHasher.summarize(List.of(asset), List.of(gap));

        assertThat(result.relationGapHash())
                .isEqualTo("9de5a02f7d3cff8ea6ad282b0d8530569ba5029f0bc15f931003dd3de3c8dac2");
        assertThat(result.relationshipStateHash())
                .isEqualTo("ee8353533626fead52dfe9e0c5e7b6db8c35d7cf8bdd0b83bf32ef8bd518d11f");
        assertThat(result.canonicalRelationGapsJson()).isEqualTo("[{\"originalFileId\":\"200\",\"reasonCode\":\"FILE_RECORD_NOT_FOUND\",\"relationHash\":\"7600c6ecaae9f218e11ad57ebde5435c0e1bfce319b4ad30713c3f66aeb0fbca\",\"relationKind\":\"ORDER_FILE\",\"relationOwnerKey\":\"833b2616036ac177e7cd4acc107c35fad3e7d2cfc91b43f767e1adfc5fe94918\",\"relationValue\":\"10.1\",\"sourceRecordId\":\"100\"}]");
        assertThat(result.canonicalRelationshipStateJson()).isEqualTo("{\"relationGaps\":[{\"originalFileId\":\"200\",\"reasonCode\":\"FILE_RECORD_NOT_FOUND\",\"relationHash\":\"7600c6ecaae9f218e11ad57ebde5435c0e1bfce319b4ad30713c3f66aeb0fbca\",\"relationKind\":\"ORDER_FILE\",\"relationOwnerKey\":\"833b2616036ac177e7cd4acc107c35fad3e7d2cfc91b43f767e1adfc5fe94918\",\"relationValue\":\"10.1\",\"sourceRecordId\":\"100\"}],\"resolvedRelations\":[{\"assetIdentity\":\"201\",\"originalFileId\":\"201\",\"relationHash\":\"3f3ea034c8a751c8539c6cfe4c97ca2792cc0364e0cddce232429d071e09b22a\",\"relationKind\":\"ORDER_FILE\",\"relationOwnerKey\":\"55cd7a30b65df209c110650d9de99aebe1a0c89d5ca300e02a913036aae17ad6\",\"relationValue\":\"10.2\",\"relationVersion\":\"2026-11-10T00:00:00.000000000\",\"sourceRecordId\":\"101\"}],\"schemaVersion\":\"relationship-state-v1\"}");
    }

    @Test
    void nullAndEmptyRelationValuesAreDifferentAndIdsMustBeCanonicalUnsignedDecimals() {
        assertThat(RelationshipStateHasher.relationHash("FLOW_CARD", "1", null, "2"))
                .isNotEqualTo(RelationshipStateHasher.relationHash("FLOW_CARD", "1", "", "2"));
        assertThatThrownBy(() -> RelationshipStateHasher.relationOwnerKey("ORDER_FILE", "0100"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sourceRecordId");
        assertThatThrownBy(() -> RelationshipStateHasher.relationHash("ORDER_FILE", "1", null, "+2"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("originalFileId");
    }

    @Test
    void relationVersionHasNineFractionDigitsAndStateOrderingIsStable() {
        assertThat(RelationshipStateHasher.formatRelationVersion(LocalDateTime.of(2026, 11, 10, 1, 2, 3, 4)))
                .isEqualTo("2026-11-10T01:02:03.000000004");

        RelationGap first = gap("2", "3", "B");
        RelationGap second = gap("1", null, "A");
        ManifestAsset firstAsset = asset("3", relation("ORDER_FILE", "3",
                RelationshipStateHasher.relationOwnerKey("ORDER_FILE", "3"), null, "3", "0",
                RelationshipStateHasher.relationHash("ORDER_FILE", "3", null, "3")));
        ManifestAsset secondAsset = asset("2", relation("ORDER_FILE", "2",
                RelationshipStateHasher.relationOwnerKey("ORDER_FILE", "2"), "", "2", "0",
                RelationshipStateHasher.relationHash("ORDER_FILE", "2", "", "2")));

        assertThat(RelationshipStateHasher.summarize(List.of(firstAsset, secondAsset), List.of(first, second)))
                .isEqualTo(RelationshipStateHasher.summarize(List.of(secondAsset, firstAsset), List.of(second, first)));
    }

    private static RelationGap gap(String sourceId, String originalFileId, String value) {
        String owner = RelationshipStateHasher.relationOwnerKey("ORDER_FILE", sourceId);
        String relationHash = RelationshipStateHasher.relationHash("ORDER_FILE", sourceId, value, originalFileId);
        return new RelationGap("ORDER_FILE", sourceId, owner, value, originalFileId,
                "FILE_RECORD_NOT_FOUND", "missing", relationHash);
    }

    private static ManifestAsset asset(String assetId, Map<String, Object> relation) {
        return new ManifestAsset(assetId, "file", "objects/" + assetId, assetId + ".bin",
                null, 1, List.of(relation));
    }

    private static Map<String, Object> relation(String kind, String sourceId, String ownerKey,
                                                 String value, String originalFileId,
                                                 String version, String relationHash) {
        Map<String, Object> relation = new LinkedHashMap<>();
        relation.put("relationKind", kind);
        relation.put("sourceRecordId", sourceId);
        relation.put("relationOwnerKey", ownerKey);
        relation.put("relationValue", value);
        relation.put("originalFileId", originalFileId);
        relation.put("relationVersion", version);
        relation.put("relationHash", relationHash);
        return relation;
    }
}
