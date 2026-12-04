package com.yigongbao.module.backup.restore;

import org.junit.jupiter.api.Test;
import org.dromara.x.file.storage.core.FileInfo;
import com.yigongbao.module.basic.file.entity.FileDetail;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.List;

/** 恢复计划必须兼容历史文件未记录源 SHA-256 的场景。 */
class RestorePlanHashTest {
    @Test
    void plannedObjectUsesEmptyHashWhenSourceHashIsUnavailable() {
        assertEquals("", PersistentRestoreSessionService.plannedSha256(null));
    }

    @Test
    void abortedSessionGetsSeparateAuditIdempotencyKey() {
        String retired = PersistentRestoreSessionService.retiredIdempotencyKey("prepare-key", "session-1");

        assertEquals(72, retired.length());
        org.junit.jupiter.api.Assertions.assertTrue(retired.startsWith("aborted-"));
        org.junit.jupiter.api.Assertions.assertNotEquals("prepare-key", retired);
    }

    @Test
    void objectMetadataLookupUsesTheTargetStoragePlatform() {
        FileInfo fileInfo = PersistentRestoreSessionService.fileInfoForObject(
                "tencent-cos-1", "backup-restore/34/session-1/", "asset-1.stl");

        assertEquals("tencent-cos-1", fileInfo.getPlatform());
        assertEquals("backup-restore/34/session-1/", fileInfo.getPath());
        assertEquals("asset-1.stl", fileInfo.getFilename());
        assertEquals(null, fileInfo.getBasePath());
    }

    @Test
    void restoreCommitRejectsBlankStableObjectUrl() {
        assertThrows(RestoreProtocolException.class,
                () -> PersistentRestoreSessionService.requireStableAccessUrl("", "asset-1"));
    }

    @Test
    void quotedHttpEtagMatchesStorageSdkEtag() {
        org.junit.jupiter.api.Assertions.assertTrue(
                PersistentRestoreSessionService.sameEtag("\"45c3fdbe68dbc44d9dd0018572704df2\"",
                        "45c3fdbe68dbc44d9dd0018572704df2"));
    }

    @Test
    void missingEtagNeverCountsAsRemoteObjectIdentityEvidence() {
        assertFalse(PersistentRestoreSessionService.sameEtag("", "remote-etag"));
        assertFalse(PersistentRestoreSessionService.sameEtag("uploaded-etag", ""));
        assertFalse(PersistentRestoreSessionService.sameEtag("", ""));
    }

    @Test
    void remoteVersionTakesPrecedenceAndEtagIsTheSafeFallback() {
        assertTrue(PersistentRestoreSessionService.sameRemoteObjectEvidence(
                "version-7", "version-7", "", ""));
        assertFalse(PersistentRestoreSessionService.sameRemoteObjectEvidence(
                "version-7", "version-8", "same-etag", "same-etag"));
        assertTrue(PersistentRestoreSessionService.sameRemoteObjectEvidence(
                "", "", "uploaded-etag", "uploaded-etag"));
        assertFalse(PersistentRestoreSessionService.sameRemoteObjectEvidence(
                "", "", "", ""));
    }

    @Test
    void restoredExistingFileAlwaysGetsANewUpdateTime() {
        FileDetail detail = new FileDetail();
        LocalDateTime oldTime = LocalDateTime.now().minusDays(1);
        detail.setUpdateTime(oldTime);

        PersistentRestoreSessionService.markRestoredExistingFile(detail);

        org.junit.jupiter.api.Assertions.assertEquals(0, detail.getIsDeleted());
        org.junit.jupiter.api.Assertions.assertTrue(detail.getUpdateTime().isAfter(oldTime));
    }

    @Test
    void restorePrepareRejectsEmptyAssetPlanBeforeCreatingSession() {
        RestoreSessionService.PrepareCommand command = new RestoreSessionService.PrepareCommand(
                "revision", "manifest", "REJECT", "request", "assets", "relations", List.of());

        assertThrows(RestoreProtocolException.class,
                () -> PersistentRestoreSessionService.requirePrepare(9L, command, "prepare-key"));
    }
}
