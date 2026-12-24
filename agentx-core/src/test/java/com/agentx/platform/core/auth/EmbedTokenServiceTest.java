package com.agentx.platform.core.auth;

import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbedTokenServiceTest {

    private static final String SECRET = String.join("-", "unit", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String NEW_SECRET =
        String.join("-", "unit", "test", "rotated", "signing", "secret", "9876543210", "fedcba");
    private static final Instant NOW = Instant.parse("2026-12-23T04:00:00Z");

    @Test
    void issuedTokenVerifiesWithBoundIdentity() {
        EmbedTokenService service = serviceAt(NOW, SECRET);

        EmbedTokenService.IssuedToken issued = service.issue("tenant-a", "workspace-1", "user-1", "agent-1", null);
        Principal principal = service.verify(issued.value());

        assertEquals("tenant-a", principal.tenantId());
        assertEquals("workspace-1", principal.workspaceId());
        assertEquals("user-1", principal.externalUserId());
        assertEquals("agent-1", principal.agentId());
        assertEquals("embed", principal.scope());
        assertEquals(issued.expiresAt(), principal.expiresAt());
        assertEquals(NOW.plusSeconds(900), issued.expiresAt());
        assertTrue(principal.roles().isEmpty());
    }

    @Test
    void tamperedTokenIsRejected() {
        EmbedTokenService service = serviceAt(NOW, SECRET);
        String token = service.issue("tenant-a", "workspace-1", "user-1", "agent-1", null).value();

        assertThrows(PlatformException.class, () -> service.verify(token + "x"));
        assertThrows(PlatformException.class, () -> service.verify("not-a-token"));
    }

    @Test
    void expiredTokenIsRejected() {
        EmbedTokenService issuer = serviceAt(NOW, SECRET);
        String token = issuer.issue("tenant-a", "workspace-1", "user-1", "agent-1", 30).value();

        EmbedTokenService verifier = serviceAt(NOW.plusSeconds(31), SECRET);
        PlatformException error = assertThrows(PlatformException.class, () -> verifier.verify(token));

        assertEquals(PlatformException.Code.UNAUTHENTICATED, error.code());
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        String token = serviceAt(NOW, SECRET)
            .issue("tenant-a", "workspace-1", "user-1", "agent-1", null)
            .value();
        EmbedTokenService other = serviceAt(NOW, "another-signing-secret-that-is-longer-than-32-bytes");

        assertThrows(PlatformException.class, () -> other.verify(token));
    }

    @Test
    void invalidTtlAndIdentityAreRejectedAtIssueTime() {
        EmbedTokenService service = serviceAt(NOW, SECRET);

        assertThrows(PlatformException.class,
            () -> service.issue("tenant-a", "workspace-1", "user-1", "agent-1", 29));
        assertThrows(PlatformException.class,
            () -> service.issue("tenant with spaces", "workspace-1", "user-1", "agent-1", 60));
    }

    @Test
    void shortSigningSecretIsRejectedAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> serviceAt(NOW, "too-short"));
    }

    @Test
    void rotatedServiceAcceptsExistingTokenUntilOldVerificationKeyIsRemoved() {
        EmbedTokenService oldService = new EmbedTokenService(
            new SigningKey("k0", SECRET), List.of(), clock(NOW));
        String oldToken = oldService
            .issue("tenant-a", "workspace-1", "user-1", "agent-1", null).value();
        EmbedTokenService rotated = new EmbedTokenService(
            new SigningKey("k1", NEW_SECRET),
            List.of(new SigningKey("k0", SECRET)),
            clock(NOW));

        Principal fromOldKey = rotated.verify(oldToken);
        assertEquals("tenant-a", fromOldKey.tenantId());
        assertEquals("user-1", fromOldKey.externalUserId());

        String newToken = rotated
            .issue("tenant-a", "workspace-1", "user-1", "agent-1", null).value();
        assertTrue(newToken.startsWith("v3.k1."));
        assertThrows(PlatformException.class, () -> oldService.verify(newToken));

        EmbedTokenService afterCleanup = new EmbedTokenService(
            new SigningKey("k1", NEW_SECRET), List.of(), clock(NOW));
        assertThrows(PlatformException.class, () -> afterCleanup.verify(oldToken));
        assertEquals("user-1",
            afterCleanup.verify(newToken).externalUserId());
    }

    @Test
    void legacyTokensWithoutKeyIdStillVerifyAgainstTheConfiguredKeyRing() throws Exception {
        String legacy = legacyV1Token(NOW, SECRET);
        EmbedTokenService rotated = new EmbedTokenService(
            new SigningKey("k1", NEW_SECRET),
            List.of(new SigningKey("k0", SECRET)),
            clock(NOW));
        EmbedTokenService activeOnly = new EmbedTokenService(
            new SigningKey("k0", SECRET), List.of(), clock(NOW));
        EmbedTokenService withoutOldKey = new EmbedTokenService(
            new SigningKey("k1", NEW_SECRET), List.of(), clock(NOW));

        assertEquals("user-legacy", rotated.verify(legacy).externalUserId());
        assertEquals("user-legacy", activeOnly.verify(legacy).externalUserId());
        assertThrows(PlatformException.class, () -> withoutOldKey.verify(legacy));
    }

    @Test
    void tokenWithUnknownKeyIdIsRejected() {
        EmbedTokenService issuer = new EmbedTokenService(
            new SigningKey("k2", NEW_SECRET), List.of(), clock(NOW));
        String token = issuer
            .issue("tenant-a", "workspace-1", "user-1", "agent-1", null).value();
        EmbedTokenService verifier = new EmbedTokenService(
            new SigningKey("k1", SECRET), List.of(), clock(NOW));

        assertThrows(PlatformException.class, () -> verifier.verify(token));
    }

    @Test
    void duplicateKeyIdsInvalidKeyIdsAndShortSecretsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new EmbedTokenService(
            new SigningKey("k1", SECRET),
            List.of(new SigningKey("k1", NEW_SECRET)),
            clock(NOW)));
        assertThrows(IllegalArgumentException.class, () -> new SigningKey("bad.id", SECRET));
        assertThrows(IllegalArgumentException.class, () -> new SigningKey("", SECRET));
        assertThrows(IllegalArgumentException.class, () -> new SigningKey("k1", "too-short"));
        assertThrows(IllegalArgumentException.class,
            () -> new SigningKey("k".repeat(33), SECRET));
        assertFalse(new SigningKey("k1", SECRET).toString().contains("signing"));
    }

    @Test
    void rolesRoundTripSortedAndDeduplicatedAndRoleLessTokensHaveNoRoles() {
        EmbedTokenService service = serviceAt(NOW, SECRET);

        String token = service.issue(
            "tenant-a", "workspace-1", "user-1", "agent-1", null,
            List.of("approver", "ops", "approver")).value();
        Principal principal = service.verify(token);

        assertEquals(java.util.Set.of("approver", "ops"), principal.roles());
        assertTrue(token.startsWith("v3.k1."));
        Principal withoutRoles = service.verify(service.issue(
            "tenant-a", "workspace-1", "user-1", "agent-1", null).value());
        assertTrue(withoutRoles.roles().isEmpty());
    }

    @Test
    void invalidRolesAreRejectedAtIssueTime() {
        EmbedTokenService service = serviceAt(NOW, SECRET);

        assertThrows(PlatformException.class, () -> service.issue(
            "tenant-a", "workspace-1", "user-1", "agent-1", null, List.of("approver", "bad role")));
        assertThrows(PlatformException.class, () -> service.issue(
            "tenant-a", "workspace-1", "user-1", "agent-1", null, List.of("1approver")));
        assertThrows(PlatformException.class, () -> service.issue(
            "tenant-a", "workspace-1", "user-1", "agent-1", null, List.of("a".repeat(65))));
        assertThrows(PlatformException.class, () -> service.issue(
            "tenant-a", "workspace-1", "user-1", "agent-1", null,
            List.of("r0", "r1", "r2", "r3", "r4", "r5", "r6", "r7",
                "r8", "r9", "r10", "r11", "r12", "r13", "r14", "r15", "r16")));
        assertThrows(PlatformException.class, () -> service.issue(
            "tenant-a", "workspace-1", "user-1", "agent-1", null,
            java.util.Arrays.asList("approver", null)));
        assertTrue(service.verify(service.issue(
            "tenant-a", "workspace-1", "user-1", "agent-1", null, null).value()).roles().isEmpty());
    }

    @Test
    void legacyV2TokenWithoutRolesStillVerifiesAndCarriesNoRoles() throws Exception {
        String legacyV2 = legacyV2Token(NOW, SECRET, "k1");
        EmbedTokenService service = serviceAt(NOW, SECRET);

        Principal principal = service.verify(legacyV2);

        assertEquals("user-v2", principal.externalUserId());
        assertTrue(principal.roles().isEmpty());
    }

    private static Clock clock(Instant instant) {
        return Clock.fixed(instant, ZoneOffset.UTC);
    }

    private static String legacyV1Token(Instant now, String secret) throws Exception {
        long issued = now.getEpochSecond();
        long expires = issued + 900;
        String payload = String.join("\n",
            "tenant-a", "workspace-1", "user-legacy", "agent-1", "embed",
            Long.toString(issued), Long.toString(expires));
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String encodedPayload = encoder.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String signedPart = "v1." + encodedPayload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = encoder.encodeToString(mac.doFinal(signedPart.getBytes(StandardCharsets.UTF_8)));
        return signedPart + "." + signature;
    }

    private static String legacyV2Token(Instant now, String secret, String keyId) throws Exception {
        long issued = now.getEpochSecond();
        long expires = issued + 900;
        String payload = String.join("\n",
            "tenant-a", "workspace-1", "user-v2", "agent-1", "embed",
            Long.toString(issued), Long.toString(expires));
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String encodedPayload = encoder.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String signedPart = "v2." + keyId + "." + encodedPayload;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = encoder.encodeToString(mac.doFinal(signedPart.getBytes(StandardCharsets.UTF_8)));
        return signedPart + "." + signature;
    }

    private static EmbedTokenService serviceAt(Instant instant, String secret) {
        Clock clock = Clock.fixed(instant, ZoneOffset.UTC);
        return new EmbedTokenService(secret, clock);
    }
}
