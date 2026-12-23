package com.agentx.platform.core.auth;

import com.agentx.platform.core.error.PlatformException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Issues and verifies short-lived, opaque-to-clients embed tokens.
 *
 * <p>The token format is private to the platform. Hosts must treat the value as
 * opaque and must obtain it from their own backend using the admin key.</p>
 */
public final class EmbedTokenService {

    private static final String VERSION = "v1";
    private static final String EMBED_SCOPE = "embed";
    private static final int DEFAULT_TTL_SECONDS = 900;
    private static final int MIN_TTL_SECONDS = 30;
    private static final int MAX_TTL_SECONDS = 3600;
    private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:@+~-]{0,127}$");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final byte[] secret;
    private final Clock clock;

    public EmbedTokenService(String signingSecret, Clock clock) {
        if (signingSecret == null || signingSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("agentx.security.signing-secret must contain at least 32 UTF-8 bytes");
        }
        this.secret = signingSecret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    public IssuedToken issue(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Integer requestedTtlSeconds
    ) {
        validateId("tenantId", tenantId);
        validateId("workspaceId", workspaceId);
        validateId("externalUserId", externalUserId);
        validateId("agentId", agentId);

        int ttlSeconds = requestedTtlSeconds == null ? DEFAULT_TTL_SECONDS : requestedTtlSeconds;
        if (ttlSeconds < MIN_TTL_SECONDS || ttlSeconds > MAX_TTL_SECONDS) {
            throw PlatformException.invalid(
                "ttlSeconds must be between " + MIN_TTL_SECONDS + " and " + MAX_TTL_SECONDS);
        }

        Instant issuedAt = clock.instant();
        long issuedEpoch = issuedAt.getEpochSecond();
        long expiresEpoch = issuedEpoch + ttlSeconds;
        String payload = String.join("\n",
            tenantId,
            workspaceId,
            externalUserId,
            agentId,
            EMBED_SCOPE,
            Long.toString(issuedEpoch),
            Long.toString(expiresEpoch)
        );
        String encodedPayload = ENCODER.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String signedPart = VERSION + "." + encodedPayload;
        String encodedSignature = ENCODER.encodeToString(sign(signedPart));
        return new IssuedToken(signedPart + "." + encodedSignature, Instant.ofEpochSecond(expiresEpoch));
    }

    public Principal verify(String token) {
        try {
            if (token == null || token.length() > 4096) {
                throw invalidToken();
            }
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3 || !VERSION.equals(parts[0])) {
                throw invalidToken();
            }
            byte[] suppliedSignature = DECODER.decode(parts[2]);
            byte[] expectedSignature = sign(parts[0] + "." + parts[1]);
            if (!MessageDigest.isEqual(expectedSignature, suppliedSignature)) {
                throw invalidToken();
            }

            String payload = new String(DECODER.decode(parts[1]), StandardCharsets.UTF_8);
            String[] fields = payload.split("\n", -1);
            if (fields.length != 7 || !EMBED_SCOPE.equals(fields[4])) {
                throw invalidToken();
            }
            validateId("tenantId", fields[0]);
            validateId("workspaceId", fields[1]);
            validateId("externalUserId", fields[2]);
            validateId("agentId", fields[3]);

            long issuedAt = Long.parseLong(fields[5]);
            long expiresAt = Long.parseLong(fields[6]);
            Instant now = clock.instant();
            if (expiresAt <= now.getEpochSecond() || issuedAt > now.getEpochSecond() + 60) {
                throw invalidToken();
            }
            return new Principal(
                fields[0],
                fields[1],
                fields[2],
                fields[3],
                fields[4],
                Instant.ofEpochSecond(expiresAt)
            );
        } catch (PlatformException e) {
            if (e.code() == PlatformException.Code.UNAUTHENTICATED) {
                throw e;
            }
            throw invalidToken();
        } catch (RuntimeException e) {
            throw invalidToken();
        }
    }

    private byte[] sign(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw PlatformException.internal("HMAC-SHA256 is not available", e);
        }
    }

    private static void validateId(String field, String value) {
        if (value == null || !SAFE_ID.matcher(value).matches()) {
            throw PlatformException.invalid(
                field + " must start with an alphanumeric character and contain at most 128 "
                    + "characters from [A-Za-z0-9._:@+~-]");
        }
    }

    private static PlatformException invalidToken() {
        return PlatformException.unauthenticated("Invalid or expired embed token");
    }

    public record IssuedToken(String value, Instant expiresAt) {
    }
}
