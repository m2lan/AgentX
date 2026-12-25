package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.OAuthRevocationView;
import com.agentx.platform.server.oauth.OAuthClientConfig;
import com.agentx.platform.server.oauth.OAuthTokenService;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuthAdminControllerTest {

    private static final String ADMIN_KEY = "oauth-admin-test-key-0123456789-abcdef";

    @Test
    void requiresTheAdminKeyAndReturnsTheRevokedClientView() {
        OAuthAdminController controller = controller();

        PlatformException missing = assertThrows(
            PlatformException.class, () -> controller.revoke(null, "crm"));
        assertEquals(PlatformException.Code.UNAUTHENTICATED, missing.code());
        PlatformException wrong = assertThrows(
            PlatformException.class, () -> controller.revoke("wrong-key", "crm"));
        assertEquals(PlatformException.Code.UNAUTHENTICATED, wrong.code());

        OAuthRevocationView view = controller.revoke(ADMIN_KEY, "crm");
        assertEquals("crm", view.client());
        assertTrue(view.revoked());
        assertEquals(PlatformException.Code.NOT_FOUND,
            assertThrows(PlatformException.class,
                () -> controller.revoke(ADMIN_KEY, "missing")).code());
    }

    private static OAuthAdminController controller() {
        OAuthClientConfig client = new OAuthClientConfig(
            "crm",
            "http://127.0.0.1:1/token",
            "http://127.0.0.1:1/revoke",
            "client-id",
            "client-secret",
            List.of("crm.read"),
            List.of("lookup_customer"),
            5,
            200
        );
        OAuthTokenService tokens = new OAuthTokenService(
            List.of(client),
            Clock.fixed(Instant.parse("2026-12-25T04:00:00Z"), ZoneOffset.UTC));
        return new OAuthAdminController(new AdminKeyVerifier(ADMIN_KEY), tokens);
    }
}
