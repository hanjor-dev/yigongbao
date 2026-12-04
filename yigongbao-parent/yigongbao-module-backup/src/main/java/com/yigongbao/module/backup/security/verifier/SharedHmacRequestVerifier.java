package com.yigongbao.module.backup.security.verifier;

import com.yigongbao.module.backup.config.BackupProperties;
import com.yigongbao.module.backup.security.crypto.CanonicalRequest;
import com.yigongbao.module.backup.security.model.MachineScope;
import com.yigongbao.module.backup.security.service.NonceRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;

/** 使用单一共享密钥验证所有备份内部请求。 */
public class SharedHmacRequestVerifier implements MachineRequestVerifier {
    private static final Logger log = LoggerFactory.getLogger(SharedHmacRequestVerifier.class);
    public static final String MACHINE_ID = "SHARED_BACKUP_CLIENT";
    public static final String KEY_ID = "SHARED_HMAC";
    private final byte[] secret;
    private final NonceRegistry nonceRegistry;
    private final BackupProperties properties;
    private final Clock clock;

    public SharedHmacRequestVerifier(byte[] secret, NonceRegistry nonceRegistry,
                                     BackupProperties properties) {
        this(secret, nonceRegistry, properties, Clock.systemUTC());
    }

    /** 可注入 Clock 的构造器仅用于稳定验证时间窗口。 */
    public SharedHmacRequestVerifier(byte[] secret, NonceRegistry nonceRegistry,
                                     BackupProperties properties, Clock clock) {
        this.secret = secret == null ? new byte[0] : secret.clone();
        this.nonceRegistry = nonceRegistry;
        this.properties = properties;
        this.clock = clock;
    }

    /** 校验签名、时间窗口和 Nonce，权限域由接口路径自动推导。 */
    @Override
    public VerifiedMachine verify(HttpServletRequest request, byte[] cachedBody) {
        try {
            if (request == null || cachedBody == null || secret.length < 32) throw rejected();
            String nonce = required(request, "X-Nonce", 256);
            String timestamp = required(request, "X-Timestamp", 32);
            String signature = required(request, "X-Signature", 64);
            if (isWrite(request)) required(request, "Idempotency-Key", 256);

            Instant requestTime = Instant.ofEpochSecond(Long.parseLong(timestamp));
            Instant now = clock.instant();
            long skew = properties.getSecurity().getClockSkewSeconds();
            if (skew < 0 || skew > 86_400 || requestTime.isBefore(now.minusSeconds(skew))
                    || requestTime.isAfter(now.plusSeconds(skew))) throw rejected();

            byte[] supplied = HexFormat.of().parseHex(signature);
            byte[] expected = sign(CanonicalRequest.createShared(request, cachedBody));
            if (!MessageDigest.isEqual(expected, supplied)) throw rejected();

            String nonceHash = CanonicalRequest.sha256Hex(nonce.getBytes(StandardCharsets.UTF_8));
            if (!nonceRegistry.register(MACHINE_ID, KEY_ID, nonceHash,
                    requestTime, now.plusSeconds(skew))) throw rejected();
            MachineScope scope = requiredScope(request);
            log.info("备份内部接口认证通过｜权限范围={}｜认证结果=ACCEPTED（通过）｜请求ID={}",
                    scope, auditRequestId(request));
            return new VerifiedMachine(MACHINE_ID, KEY_ID, scope);
        } catch (MachineVerificationException exception) {
            log.warn("备份内部接口认证拒绝｜认证结果=REJECTED（拒绝）｜请求ID={}｜拒绝原因=签名、时间窗口、Nonce或权限范围校验未通过",
                    auditRequestId(request));
            throw exception;
        } catch (IllegalArgumentException | DateTimeException exception) {
            log.warn("备份内部接口认证拒绝｜认证结果=REJECTED（拒绝）｜请求ID={}｜拒绝原因=认证参数格式非法",
                    auditRequestId(request));
            throw rejected();
        }
    }

    private byte[] sign(String canonical) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", exception);
        }
    }

    private static MachineScope requiredScope(HttpServletRequest request) {
        String path = request.getRequestURI();
        String context = request.getContextPath() == null ? "" : request.getContextPath();
        if (!context.isEmpty() && path.startsWith(context)) path = path.substring(context.length());
        if (path.startsWith("/internal/restore/")) return MachineScope.RESTORE;
        if (path.startsWith("/internal/cleanup/")) {
            return path.contains("/permits") || path.contains("/permit-requests")
                    ? MachineScope.CLEANUP_PERMIT : MachineScope.CLEANUP;
        }
        if (path.startsWith("/internal/backup/v1/accounts")
                || path.startsWith("/internal/backup/v1/users")) return MachineScope.ACCOUNT;
        if (path.startsWith("/internal/backup/")) return MachineScope.MANIFEST;
        throw rejected();
    }

    private static boolean isWrite(HttpServletRequest request) {
        String method = request.getMethod().toUpperCase(Locale.ROOT);
        return !"GET".equals(method) && !"HEAD".equals(method) && !"OPTIONS".equals(method);
    }

    private static String required(HttpServletRequest request, String name, int maxLength) {
        String value = request.getHeader(name);
        if (value == null || value.isBlank() || value.length() > maxLength
                || value.chars().anyMatch(character -> character < 0x20 || character == 0x7f)) {
            throw rejected();
        }
        return value;
    }

    private static MachineVerificationException rejected() {
        return new MachineVerificationException();
    }

    private static String auditRequestId(HttpServletRequest request) {
        if (request == null) return "-";
        String value = request.getHeader("X-Request-Id");
        return value == null || value.isBlank() || value.length() > 128 ? "-" : value;
    }
}
