package com.agentx.platform.core.auth;

import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmbedTokenServiceTest {

    private static final String SECRET = String.join("-", "unit", "test", "signing", "secret", "0123456789", "abcdef");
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

    private static EmbedTokenService serviceAt(Instant instant, String secret) {
        Clock clock = Clock.fixed(instant, ZoneOffset.UTC);
        return new EmbedTokenService(secret, clock);
    }
}
