package com.agentx.platform.core.auth;

import com.agentx.platform.core.error.PlatformException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Issues and verifies short-lived, opaque-to-clients embed tokens.
 *
 * <p>The token format is private to the platform. Hosts must treat the value as
 * opaque and must obtain it from their own backend using the admin key.</p>
 *
 * <p>New tokens are signed with the active key, carry its public key id and a
 * bounded set of host-issued roles so a rotation can keep the previous key
 * available for verification until all old tokens have expired. Legacy v2
 * tokens without roles and v1 tokens without a key id remain verifiable.</p>
 */
public final class EmbedTokenService {

    private static final String VERSION_V1 = "v1";
    private static final String VERSION_V2 = "v2";
    private static final String VERSION_V3 = "v3";
    private static final String EMBED_SCOPE = "embed";
    private static final int DEFAULT_TTL_SECONDS = 900;
    private static final int MIN_TTL_SECONDS = 30;
    private static final int MAX_TTL_SECONDS = 3600;
    private static final int MAX_ROLES = 16;
    private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:@+~-]{0,127}$");
    private static final Pattern SAFE_ROLE = Pattern.compile("^[A-Za-z][A-Za-z0-9_.:-]{0,63}$");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final SigningKey activeKey;
    private final Map<String, SigningKey> keysById;
    private final List<SigningKey> verificationRing;
    private final Clock clock;

    /**
     * Compatibility constructor with one active key ({@code k1}) and no
     * previous verification keys.
     */
    public EmbedTokenService(String signingSecret, Clock clock) {
        this(new SigningKey("k1", signingSecret), List.of(), clock);
    }

    /**
     * @param activeKey key used to sign every newly issued token
     * @param verificationKeys additional keys that may verify existing tokens;
     *     never used to issue new tokens
     */
    public EmbedTokenService(
        SigningKey activeKey,
        List<SigningKey> verificationKeys,
        Clock clock
    ) {
        this.activeKey = Objects.requireNonNull(activeKey, "activeKey");
        this.clock = Objects.requireNonNull(clock, "clock");
        Map<String, SigningKey> ring = new LinkedHashMap<>();
        ring.put(activeKey.keyId(), activeKey);
        for (SigningKey key : verificationKeys == null ? List.<SigningKey>of() : verificationKeys) {
            Objects.requireNonNull(key, "verificationKey");
            if (ring.putIfAbsent(key.keyId(), key) != null) {
                throw new IllegalArgumentException("signing key id must be unique: " + key.keyId());
            }
        }
        this.keysById = Map.copyOf(ring);
        this.verificationRing = List.copyOf(ring.values());
    }

    /**
     * Public key id used to sign newly issued tokens; never a secret.
     */
    public String activeKeyId() {
        return activeKey.keyId();
    }

    /**
     * Additional verification key ids in configured order, excluding active.
     */
    public List<String> verificationKeyIds() {
        return verificationRing.stream()
            .filter(key -> !key.keyId().equals(activeKey.keyId()))
            .map(SigningKey::keyId)
            .toList();
    }

    public IssuedToken issue(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Integer requestedTtlSeconds
    ) {
        return issue(tenantId, workspaceId, externalUserId, agentId, requestedTtlSeconds, List.of());
    }

    public IssuedToken issue(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Integer requestedTtlSeconds,
        List<String> roles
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
        List<String> normalizedRoles = normalizeRoles(roles);
        String payload = String.join("\n",
            tenantId,
            workspaceId,
            externalUserId,
            agentId,
            EMBED_SCOPE,
            Long.toString(issuedEpoch),
            Long.toString(expiresEpoch),
            String.join(",", normalizedRoles)
        );
        String encodedPayload = ENCODER.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String signedPart = VERSION_V3 + "." + activeKey.keyId() + "." + encodedPayload;
        String encodedSignature = ENCODER.encodeToString(sign(activeKey, signedPart));
        return new IssuedToken(signedPart + "." + encodedSignature, Instant.ofEpochSecond(expiresEpoch));
    }

    public Principal verify(String token) {
        try {
            if (token == null || token.length() > 4096) {
                throw invalidToken();
            }
            String[] parts = token.split("\\.", -1);
            String payload;
            boolean roleAware = VERSION_V3.equals(parts[0]);
            if (parts.length == 4
                && (VERSION_V2.equals(parts[0]) || VERSION_V3.equals(parts[0]))) {
                SigningKey key = keysById.get(parts[1]);
                if (key == null) {
                    throw invalidToken();
                }
                verifySignature(key, parts[0] + "." + parts[1] + "." + parts[2], parts[3]);
                payload = decodePayload(parts[2]);
                return parsePrincipal(payload, roleAware);
            } else if (parts.length == 3 && VERSION_V1.equals(parts[0])) {
                verifyLegacySignature(parts[0] + "." + parts[1], parts[2]);
                payload = decodePayload(parts[1]);
            } else {
                throw invalidToken();
            }
            return parsePrincipal(payload, false);
        } catch (PlatformException e) {
            if (e.code() == PlatformException.Code.UNAUTHENTICATED) {
                throw e;
            }
            throw invalidToken();
        } catch (RuntimeException e) {
            throw invalidToken();
        }
    }

    private void verifySignature(SigningKey key, String signedPart, String encodedSignature) {
        byte[] suppliedSignature = DECODER.decode(encodedSignature);
        if (!MessageDigest.isEqual(sign(key, signedPart), suppliedSignature)) {
            throw invalidToken();
        }
    }

    /**
     * Tokens issued before key ids existed carry no key id. Try every configured
     * key so an in-flight token survives an upgrade and one rotation; removing
     * the old verification key revokes those tokens.
     */
    private void verifyLegacySignature(String signedPart, String encodedSignature) {
        byte[] suppliedSignature = DECODER.decode(encodedSignature);
        for (SigningKey key : verificationRing) {
            if (MessageDigest.isEqual(sign(key, signedPart), suppliedSignature)) {
                return;
            }
        }
        throw invalidToken();
    }

    private static String decodePayload(String encodedPayload) {
        return new String(DECODER.decode(encodedPayload), StandardCharsets.UTF_8);
    }

    private Principal parsePrincipal(String payload, boolean roleAware) {
        String[] fields = payload.split("\n", -1);
        if (fields.length != (roleAware ? 8 : 7) || !EMBED_SCOPE.equals(fields[4])) {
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
        Set<String> roles = roleAware ? decodeRoles(fields[7]) : Set.of();
        return new Principal(
            fields[0],
            fields[1],
            fields[2],
            fields[3],
            fields[4],
            Instant.ofEpochSecond(expiresAt),
            roles
        );
    }

    private static List<String> normalizeRoles(List<String> roles) {
        if (roles == null || roles.isEmpty()) {
            return List.of();
        }
        TreeSet<String> normalized = new TreeSet<>();
        for (String role : roles) {
            if (role == null || !SAFE_ROLE.matcher(role).matches()) {
                throw PlatformException.invalid(
                    "roles must be names starting with a letter and containing at most 64 "
                        + "characters from [A-Za-z0-9_.:-]");
            }
            normalized.add(role);
            if (normalized.size() > MAX_ROLES) {
                throw PlatformException.invalid("roles must contain at most " + MAX_ROLES + " entries");
            }
        }
        return List.copyOf(normalized);
    }

    private static Set<String> decodeRoles(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        String[] entries = raw.split(",", -1);
        if (entries.length > MAX_ROLES) {
            throw invalidToken();
        }
        Set<String> roles = new LinkedHashSet<>();
        for (String role : entries) {
            if (!SAFE_ROLE.matcher(role).matches()) {
                throw invalidToken();
            }
            roles.add(role);
        }
        return Set.copyOf(roles);
    }

    private byte[] sign(SigningKey key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.secretBytes(), "HmacSHA256"));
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
