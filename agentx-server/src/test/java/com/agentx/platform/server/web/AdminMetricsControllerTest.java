package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.metrics.RuntimeMetricsSnapshot;
import com.agentx.platform.protocol.RuntimeMetricsView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminMetricsControllerTest {

    private static final String ADMIN_KEY =
        "admin-metrics-key-0123456789abcdef0123456789";
    private static final Instant NOW = Instant.parse("2026-12-25T08:00:00Z");

    @Test
    void requiresAdminKeyAndReturnsTheOperationalSnapshot() {
        RuntimeMetricsSnapshot snapshot = new RuntimeMetricsSnapshot(
            Map.of("succeeded", 2L),
            Map.of("tool.call.completed", 1L),
            Map.of("executed", 1L),
            3, 4, 500,
            Map.of("USD", new BigDecimal("1.250000000000")),
            2, 1, 1
        );
        AdminMetricsController controller = new AdminMetricsController(
            new AdminKeyVerifier(ADMIN_KEY),
            () -> snapshot,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.metrics(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.metrics("wrong")).code());

        RuntimeMetricsView view = controller.metrics(ADMIN_KEY);
        assertEquals(Map.of("succeeded", 2L), view.runsByStatus());
        assertEquals(Map.of("tool.call.completed", 1L), view.toolEventsByType());
        assertEquals(Map.of("executed", 1L), view.approvalsByStatus());
        assertEquals(3, view.sessions());
        assertEquals(4, view.runStartsUsedTotal());
        assertEquals(500, view.tokensUsedTotal());
        assertEquals(new BigDecimal("1.250000000000"), view.costUsedByCurrency().get("USD"));
        assertEquals(2, view.quotaWindowRows());
        assertEquals(1, view.oauthConnections());
        assertEquals(1, view.oauthStateRows());
        assertEquals(NOW, view.generatedAt());
    }
}
