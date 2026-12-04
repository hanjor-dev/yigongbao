package com.yigongbao.module.backup.restore;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.module.backup.common.enums.BackupErrorCode;
import com.yigongbao.module.backup.manifest.OrderManifestService;
import com.yigongbao.module.backup.restore.entity.RestorePlanEntity;
import com.yigongbao.module.backup.restore.entity.RestoreSessionEntity;
import com.yigongbao.module.backup.restore.mapper.*;
import com.yigongbao.module.basic.file.mapper.FileDetailMapper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import com.yigongbao.common.entity.OrderMainEntity;
import org.dromara.x.file.storage.core.FileStorageService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class RestoreCommitLockingTest {
    @Test
    void commitRevalidatesThroughTheLockingRelationshipSnapshot() {
        RestoreSessionMapper sessions = mock(RestoreSessionMapper.class);
        RestorePlanMapper plans = mock(RestorePlanMapper.class);
        OrderManifestService manifests = mock(OrderManifestService.class);
        OrderMainMapper orders = mock(OrderMainMapper.class);
        RestoreSessionEntity session = new RestoreSessionEntity();
        session.setId(1L); session.setOrderId(42L); session.setRestoreSessionId("s");
        session.setSessionStatus("PREPARED"); session.setManifestSchemaVersion(2);
        session.setConflictPolicy("CONFIRM_OVERWRITE");
        RestorePlanEntity plan = new RestorePlanEntity();
        plan.setSessionId(1L); plan.setPlanStatus("ACTIVE"); plan.setSignedPlanDigest("plan");
        plan.setUploadTargetsJson("{}"); plan.setRelationGapsJson("[]");
        when(sessions.selectByRestoreSessionIdForUpdate("s")).thenReturn(session);
        when(plans.selectOne(any())).thenReturn(plan);
        OrderMainEntity lockedOrder = new OrderMainEntity(); lockedOrder.setId(42L);
        when(orders.selectOne(any())).thenReturn(lockedOrder);
        RestoreProtocolException lockedConflict = new RestoreProtocolException(
                BackupErrorCode.RESTORE_CONFLICT, "locked state changed");
        when(manifests.createRelationshipStateForUpdate(42L)).thenThrow(lockedConflict);
        PersistentRestoreSessionService service = new PersistentRestoreSessionService(
                sessions, plans, mock(RestoreObjectMapper.class), mock(RestoreCommitMapper.class),
                orders, manifests, mock(FileDetailMapper.class),
                mock(ProductionRecordMapper.class), mock(FileStorageService.class), new ObjectMapper());

        assertThatThrownBy(() -> service.commit("s",
                new RestoreSessionService.CommitCommand("plan", List.of(
                        new RestoreSessionService.UploadedAsset("a", "key", "v", "e", 1, "a".repeat(64)))), "c"))
                .isSameAs(lockedConflict);
        verify(manifests).createRelationshipStateForUpdate(42L);
        verify(manifests, never()).createRelationshipState(42L);
    }
}
