package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.ApplicationInfoView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminApplicationInfoControllerTest {

    private static final String ADMIN_KEY = "{{SECRET_vz3i6zg5}}-admin-controller-test-key";
    private static final Instant NOW = Instant.parse("2026-12-26T12:00:00Z");

    @Test
    void exposesVersionJvmAndUptimeWithoutSecrets() {
        Instant startedAt = NOW.minusSeconds(125);
        AdminApplicationInfoController controller = new AdminApplicationInfoController(
            new AdminKeyVerifier(ADMIN_KEY),
            Clock.fixed(NOW, ZoneOffset.UTC),
            "0.121.0-SNAPSHOT",
            "17.0.12",
            startedAt);

        ApplicationInfoView view = controller.info(ADMIN_KEY);

        assertEquals("0.121.0-SNAPSHOT", view.version());
        assertEquals("17.0.12", view.javaVersion());
        assertEquals(startedAt, view.startedAt());
        assertEquals(125, view.uptimeSeconds());
        assertEquals(NOW, view.checkedAt());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.info(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.info(ADMIN_KEY + "-wrong")).code());
    }
}
