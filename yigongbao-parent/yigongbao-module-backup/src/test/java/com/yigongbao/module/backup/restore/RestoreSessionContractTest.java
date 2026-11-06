package com.yigongbao.module.backup.restore;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 恢复接口协议回归测试。
 *
 * <p>本地备份服务依赖这些字段直接上传至 COS；缺失任一字段都会使线上恢复在
 * prepare 阶段中断，因此在控制器之外保留轻量契约测试。</p>
 */
class RestoreSessionContractTest {

    @Test
    void preparedSession_shouldExposeSignedPlanAndUploadTargets() {
        RestoreSessionService.RestoreSession session = new RestoreSessionService.RestoreSession(
                "session-1", 7L, "PREPARED", "revision", "manifest", "relations",
                "plan", Map.of("file-1", "https://cos.example/upload"), List.of(), null);

        assertEquals("plan", session.signedPlanDigest());
        assertEquals("https://cos.example/upload", session.uploadTargets().get("file-1"));
    }
}
