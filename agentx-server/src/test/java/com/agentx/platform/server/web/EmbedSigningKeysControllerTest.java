package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.SigningKey;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.EmbedSigningKeysView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmbedSigningKeysControllerTest {

    private static final String ADMIN_KEY = "agentx-admin-test-key-0123456789";

    @Test
    void returnsOnlyKeyIdsToAdmin() {
        EmbedTokenService tokens = new EmbedTokenService(
            new SigningKey("k2", "test-signing-secret-for-embed-token-rotation-0002"),
            List.of(new SigningKey("k1", "test-signing-secret-for-embed-token-rotation-0001")),
            Clock.fixed(Instant.parse("2026-12-26T00:00:00Z"), ZoneOffset.UTC));
        EmbedSigningKeysController controller = new EmbedSigningKeysController(
            new AdminKeyVerifier(ADMIN_KEY), tokens);

        EmbedSigningKeysView view = controller.get(ADMIN_KEY);
        assertEquals("k2", view.activeKeyId());
        assertEquals(List.of("k1"), view.verificationKeyIds());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.get(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.get(ADMIN_KEY + "-wrong")).code());
    }
}
