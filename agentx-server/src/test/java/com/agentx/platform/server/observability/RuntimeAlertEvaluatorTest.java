package com.agentx.platform.server.observability;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.metrics.RuntimeMetricsSnapshot;
import com.agentx.platform.protocol.RuntimeAlertView;
import com.agentx.platform.server.config.AlertThresholdsProperties;
import com.agentx.platform.server.security.AdminKeyVerifier;
import com.agentx.platform.server.web.AdminAlertsController;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeAlertEvaluatorTest {

    private static final String ADMIN_KEY = "alerts-admin-key-{{SECRET_8d3l7qxz}}";
    private static final Instant NOW = Instant.parse("2026-12-26T08:00:00Z");

    @Test
    void evaluatesOnlyConfiguredExceededAggregateThresholdsAndIsAdminOnly() {
        RuntimeMetricsSnapshot snapshot = new RuntimeMetricsSnapshot(
            Map.of("failed", 2L, "succeeded", 1L),
            Map.of("tool.call.failed", 3L),
            Map.of("pending", 5L),
            7, 1, 2, Map.of("USD", BigDecimal.ONE), 3, 4, 5
        );
        AlertThresholdsProperties properties = new AlertThresholdsProperties();
        properties.setFailedRunsThreshold(1L);
        properties.setFailedToolEventsThreshold(2L);
        properties.setPendingApprovalsThreshold(5L);
        RuntimeAlertEvaluator evaluator =
            new RuntimeAlertEvaluator(() -> snapshot, properties);
        AdminAlertsController controller = new AdminAlertsController(
            new AdminKeyVerifier(ADMIN_KEY), evaluator, Clock.fixed(NOW, ZoneOffset.UTC));

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.alerts(null)).code());
        RuntimeAlertView view = controller.alerts(ADMIN_KEY);
        assertEquals(NOW, view.generatedAt());
        assertEquals(2, view.alerts().size());
        assertEquals("failed-runs", view.alerts().get(0).name());
        assertEquals(2, view.alerts().get(0).value());
        assertEquals(1, view.alerts().get(0).threshold());
        assertEquals("failed-tool-events", view.alerts().get(1).name());
        assertEquals(3, view.alerts().get(1).value());
        assertEquals(2, view.alerts().get(1).threshold());
        assertTrue(view.alerts().stream().noneMatch(alert -> alert.name().equals("pending-approvals")));

        properties.setFailedRunsThreshold(-1L);
        IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class,
            () -> new RuntimeAlertEvaluator(() -> snapshot, properties));
        assertTrue(invalid.getMessage().contains("failed-runs-threshold"));
    }
}
