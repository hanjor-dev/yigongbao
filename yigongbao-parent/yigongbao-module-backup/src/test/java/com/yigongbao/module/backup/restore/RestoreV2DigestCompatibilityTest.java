package com.yigongbao.module.backup.restore;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yigongbao.module.backup.manifest.RelationshipStateHasher;
import com.yigongbao.module.backup.manifest.model.ManifestAsset;
import com.yigongbao.module.backup.restore.mapper.RestoreCommitMapper;
import com.yigongbao.module.backup.restore.mapper.RestoreObjectMapper;
import com.yigongbao.module.backup.restore.mapper.RestorePlanMapper;
import com.yigongbao.module.backup.restore.mapper.RestoreSessionMapper;
import com.yigongbao.module.basic.file.mapper.FileDetailMapper;
import com.yigongbao.module.order.mapper.OrderMainMapper;
import com.yigongbao.module.production.record.mapper.ProductionRecordMapper;
import org.dromara.x.file.storage.core.FileStorageService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

class RestoreV2DigestCompatibilityTest {
    @Test
    void v2DigestValidationUsesRelationshipStateHashInsteadOfLegacyRelationSetHash() throws Exception {
        ObjectMapper json = new ObjectMapper();
        Map<String, Object> relation = new LinkedHashMap<>();
        relation.put("relationKind", "DESIGN_MODEL");
        relation.put("sourceRecordId", "1");
        relation.put("relationOwnerKey", "owner");
        relation.put("relationVersion", "0");
        relation.put("relationHash", "hash");
        relation.put("originalFileId", "10");
        relation.put("originalUrl", "orders/a.txt");
        var restoreAsset = new RestoreSessionService.RestoreAsset(
                "10", "a.txt", 1, null, "COS", "orders/a.txt", List.of(relation));
        String relationshipStateHash = RelationshipStateHasher.summarize(
                List.of(new ManifestAsset("10", "RESTORE", "orders/a.txt", "a.txt", null, 1,
                        List.of(relation))), List.of()).relationshipStateHash();
        String manifestSha = "a".repeat(64);
        String assetSetDigest = sha256(json.writeValueAsString(List.of("10")));
        String requestDigest = sha256("42\n" + manifestSha + "\n" + assetSetDigest + "\n" + relationshipStateHash);
        var command = new RestoreSessionService.PrepareCommand(
                "revision", manifestSha, "REJECT", requestDigest, assetSetDigest, "b".repeat(64),
                2, "COMPLETE", relationshipStateHash, List.of(), List.of(restoreAsset));
        PersistentRestoreSessionService service = new PersistentRestoreSessionService(
                mock(RestoreSessionMapper.class), mock(RestorePlanMapper.class), mock(RestoreObjectMapper.class),
                mock(RestoreCommitMapper.class), mock(OrderMainMapper.class), mock(com.yigongbao.module.backup.manifest.OrderManifestService.class),
                mock(FileDetailMapper.class), mock(ProductionRecordMapper.class), mock(FileStorageService.class), json);

        assertThatCode(() -> invokeDigestValidation(service, 42L, command)).doesNotThrowAnyException();
    }

    private static void invokeDigestValidation(PersistentRestoreSessionService service, Long orderId,
                                               RestoreSessionService.PrepareCommand command) throws Throwable {
        Method method = PersistentRestoreSessionService.class.getDeclaredMethod(
                "validateSnapshotDigests", Long.class, RestoreSessionService.PrepareCommand.class);
        method.setAccessible(true);
        try {
            method.invoke(service, orderId, command);
        } catch (InvocationTargetException exception) {
            throw exception.getCause();
        }
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
