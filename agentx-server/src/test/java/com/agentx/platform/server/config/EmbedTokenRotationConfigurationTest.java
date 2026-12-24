package com.agentx.platform.server.config;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.auth.SigningKey;
import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbedTokenRotationConfigurationTest {

    private static final String OLD_SECRET =
        String.join("-", "unit", "test", "old", "signing", "secret", "0123456789", "abcdef");
    private static final String NEW_SECRET =
        String.join("-", "unit", "test", "new", "signing", "secret", "9876543210", "fedcba");
    private static final Instant NOW = Instant.parse("2026-12-24T02:00:00Z");

    @Test
    void bindsRotationKeyRingAndVerifiesTokensFromThePreviousKey() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("agentx.security.signing-secret", NEW_SECRET);
        source.put("agentx.security.signing-key-id", "k2");
        source.put("agentx.security.verification-keys[0].id", "k1");
        source.put("agentx.security.verification-keys[0].secret", OLD_SECRET);
        SecurityProperties properties = new Binder(new MapConfigurationPropertySource(source))
            .bind("agentx.security", SecurityProperties.class)
            .get();
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        PlatformConfiguration configuration = new PlatformConfiguration();

        assertEquals("k2", properties.getSigningKeyId());
        assertEquals(1, properties.getVerificationKeys().size());
        assertEquals("k1", properties.getVerificationKeys().get(0).getId());

        String oldToken = new EmbedTokenService(
            new SigningKey("k1", OLD_SECRET), List.of(), clock)
            .issue("tenant-a", "workspace-1", "alice", "agent-1", null)
            .value();
        EmbedTokenService service = configuration.embedTokenService(properties, clock);

        Principal fromOldKey = service.verify(oldToken);
        assertEquals("alice", fromOldKey.externalUserId());

        String newToken = service
            .issue("tenant-a", "workspace-1", "alice", "agent-1", null)
            .value();
        assertTrue(newToken.startsWith("v2.k2."));

        properties.getVerificationKeys().clear();
        EmbedTokenService afterOldKeyRemoval = configuration.embedTokenService(properties, clock);
        assertThrows(PlatformException.class, () -> afterOldKeyRemoval.verify(oldToken));
        assertEquals("alice", afterOldKeyRemoval.verify(newToken).externalUserId());
    }

    @Test
    void defaultsTheActiveKeyIdToK1WhenOnlyTheLegacySecretIsConfigured() {
        SecurityProperties properties = new Binder(new MapConfigurationPropertySource(
            Map.of("agentx.security.signing-secret", NEW_SECRET)))
            .bind("agentx.security", SecurityProperties.class)
            .get();

        assertEquals("k1", properties.getSigningKeyId());
        assertTrue(properties.getVerificationKeys().isEmpty());

        EmbedTokenService service = new PlatformConfiguration().embedTokenService(
            properties, Clock.fixed(NOW, ZoneOffset.UTC));
        String token = service.issue("tenant-a", "workspace-1", "alice", "agent-1", null).value();
        assertTrue(token.startsWith("v2.k1."));
        assertEquals("alice", service.verify(token).externalUserId());
    }
}
