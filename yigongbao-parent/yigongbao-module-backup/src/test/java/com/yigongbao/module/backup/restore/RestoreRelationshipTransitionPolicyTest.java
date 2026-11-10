package com.yigongbao.module.backup.restore;

import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.manifest.model.RelationGap;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RestoreRelationshipTransitionPolicyTest {
    private static final String OWNER = "a".repeat(64);

    @Test
    void overwriteAllowsSameResolvedFileMissingSameFileAndRepairedGap() {
        assertDoesNotThrow(() -> RestoreRelationshipTransitionPolicy.validateOverwrite(
                List.of(asset("10")), List.of(), List.of(asset("10")), List.of()));
        assertDoesNotThrow(() -> RestoreRelationshipTransitionPolicy.validateOverwrite(
                List.of(asset("10")), List.of(), List.of(), List.of(gap("10"))));
        assertDoesNotThrow(() -> RestoreRelationshipTransitionPolicy.validateOverwrite(
                List.of(), List.of(gap("10")), List.of(asset("20")), List.of()));
        assertDoesNotThrow(() -> RestoreRelationshipTransitionPolicy.validateOverwrite(
                List.of(), List.of(gap("10")), List.of(), List.of(gap("10"))));
    }

    @Test
    void everyPolicyRejectsReboundDeletedTransferredOrRetypedRelations() {
        assertThrows(RestoreProtocolException.class, () -> RestoreRelationshipTransitionPolicy.validateOverwrite(
                List.of(asset("10")), List.of(), List.of(asset("20")), List.of()));
        assertThrows(RestoreProtocolException.class, () -> RestoreRelationshipTransitionPolicy.validateOverwrite(
                List.of(asset("10")), List.of(), List.of(), List.of()));
        assertThrows(RestoreProtocolException.class, () -> RestoreRelationshipTransitionPolicy.validateOverwrite(
                List.of(asset("10")), List.of(), List.of(), List.of(gap(null))));
    }

    @Test
    void overwritePreservesRelationsAddedAfterBackup() {
        ManifestAsset added = new ManifestAsset("20", "OTHER", "key", "b", null, 1,
                List.of(relation("20", "b".repeat(64))));
        assertDoesNotThrow(() -> RestoreRelationshipTransitionPolicy.validateOverwrite(
                List.of(asset("10")), List.of(), List.of(asset("10"), added), List.of()));
    }

    private static ManifestAsset asset(String fileId) {
        return new ManifestAsset(fileId, "ORDER_FILE", "key", "a", null, 1,
                List.of(relation(fileId, OWNER)));
    }

    private static Map<String, Object> relation(String fileId, String owner) {
        return Map.of("relationKind", "ORDER_FILE", "sourceRecordId", "1", "relationOwnerKey", owner,
                "relationValue", "1", "originalFileId", fileId, "relationVersion", "0",
                "relationHash", "c".repeat(64));
    }

    private static RelationGap gap(String fileId) {
        return new RelationGap("ORDER_FILE", "1", OWNER, "1", fileId,
                "FILE_RECORD_NOT_FOUND", "missing", "d".repeat(64));
    }
}
