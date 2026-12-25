package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.auth.SigningKey;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.CreateEmbedTokenRequest;
import com.agentx.platform.protocol.EmbedTokenResponse;
import com.agentx.platform.protocol.RoleCatalogView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbedTokenRoleCatalogControllerTest {

    private static final String ADMIN_KEY =
        "role-catalog-test-admin-key-0123456789";
    private static final Instant NOW = Instant.parse("2026-12-25T08:00:00Z");

    @Test
    void catalogRestrictsNewEmbedTokenRolesAndIsReadableByAdminKey() {
        EmbedTokenService tokens = new EmbedTokenService(
            new SigningKey("k1", "role-catalog-test-signing-secret-0123456789"),
            List.of(),
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
        RoleCatalog catalog = new RoleCatalog(List.of("approver", "auditor"));
        EmbedTokenController tokenController =
            new EmbedTokenController(new AdminKeyVerifier(ADMIN_KEY), tokens, catalog);
        AdminRoleCatalogController roleController =
            new AdminRoleCatalogController(new AdminKeyVerifier(ADMIN_KEY), catalog);

        EmbedTokenResponse issued = tokenController.issue(
            ADMIN_KEY,
            new CreateEmbedTokenRequest(
                "tenant-a", "workspace-1", "alice", "agent-1", 600, List.of("approver"))
        );
        Principal principal = tokens.verify(issued.token());
        assertTrue(principal.roles().contains("approver"));

        PlatformException denied = assertThrows(PlatformException.class, () ->
            tokenController.issue(
                ADMIN_KEY,
                new CreateEmbedTokenRequest(
                    "tenant-a", "workspace-1", "alice", "agent-1", 600, List.of("admin"))
            )
        );
        assertEquals(PlatformException.Code.INVALID_REQUEST, denied.code());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> roleController.roles(null)).code());
        RoleCatalogView view = roleController.roles(ADMIN_KEY);
        assertTrue(view.restricted());
        assertEquals(List.of("approver", "auditor"), view.roles());
    }
}
