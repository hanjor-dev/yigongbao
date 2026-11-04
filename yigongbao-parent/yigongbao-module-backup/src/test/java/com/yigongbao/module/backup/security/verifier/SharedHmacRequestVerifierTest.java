package com.yigongbao.module.backup.security.verifier;

import com.yigongbao.module.backup.config.BackupProperties;
import com.yigongbao.module.backup.security.crypto.CanonicalRequest;
import com.yigongbao.module.backup.security.model.MachineScope;
import com.yigongbao.module.backup.security.service.NonceRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 共享密钥 HMAC 契约测试。 */
class SharedHmacRequestVerifierTest {
    private static final byte[] SECRET = "shared-production-secret-32-bytes!".getBytes(StandardCharsets.UTF_8);
    private static final Instant NOW = Instant.parse("2026-10-29T08:00:00Z");
    private final Set<String> nonces = ConcurrentHashMap.newKeySet();

    @Test
    void acceptsSharedSignatureWithoutKeyIdOrScopeHeaders() {
        MockHttpServletRequest request = signed("GET", "/internal/backup/v1/accounts", "pageSize=200", "nonce-1", null);
        SharedHmacRequestVerifier verifier = verifier();

        VerifiedMachine machine = verifier.verify(request, new byte[0]);

        assertThat(machine.machineId()).isEqualTo("SHARED_BACKUP_CLIENT");
        assertThat(machine.scope()).isEqualTo(MachineScope.ACCOUNT);
        assertThat(request.getHeader("X-Key-Id")).isNull();
        assertThat(request.getHeader("X-Scope")).isNull();
    }

    @Test
    void rejectsReplayOfTheSameNonce() {
        MockHttpServletRequest request = signed("POST", "/internal/cleanup/v1/evaluate", null, "nonce-replay", "idem-1");
        SharedHmacRequestVerifier verifier = verifier();

        verifier.verify(request, new byte[0]);

        assertThatThrownBy(() -> verifier.verify(request, new byte[0]))
                .isInstanceOf(MachineVerificationException.class);
    }

    private SharedHmacRequestVerifier verifier() {
        BackupProperties properties = new BackupProperties();
        properties.getSecurity().setClockSkewSeconds(300);
        NonceRegistry registry = (machineId, keyId, nonceHash, requestTime, expiresAt) -> nonces.add(nonceHash);
        return new SharedHmacRequestVerifier(SECRET, registry, properties,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private MockHttpServletRequest signed(String method, String path, String query, String nonce,
                                          String idempotencyKey) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setQueryString(query);
        request.addHeader("X-Timestamp", Long.toString(NOW.getEpochSecond()));
        request.addHeader("X-Nonce", nonce);
        if (idempotencyKey != null) request.addHeader("Idempotency-Key", idempotencyKey);
        request.addHeader("X-Signature", hmac(CanonicalRequest.createShared(request, new byte[0])));
        return request;
    }

    private static String hmac(String canonical) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }
}
