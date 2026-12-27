package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.metrics.RuntimeMetricsSnapshot;
import com.agentx.platform.protocol.RuntimeMetricsView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
            Clock.fixed(NOW, ZoneOffset.UTC),
            NOW.minusSeconds(90)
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

    @Test
    void prometheusScrapeUsesTheSameAdminKeyAndRendersPointInTimeGauges() {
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
            Clock.fixed(NOW, ZoneOffset.UTC),
            NOW.minusSeconds(90)
        );

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.prometheus(null)).code());
        ResponseEntity<String> response = controller.prometheus(ADMIN_KEY);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("text/plain;version=0.0.4;charset=utf-8",
            response.getHeaders().getContentType().toString());
        assertTrue(response.getBody().contains("# TYPE agentx_runs gauge\n"));
        assertTrue(response.getBody().contains("agentx_runs{status=\"succeeded\"} 2\n"));
        assertTrue(response.getBody().contains(
            "agentx_cost_used_total{currency=\"USD\"} 1.250000000000\n"));
        assertTrue(response.getBody().contains(
            "agentx_app_info{version=\"" + ApplicationBuildInfo.version() + "\"} 1\n"));
        assertTrue(response.getBody().contains(
            "agentx_app_started_timestamp_seconds "
                + BigDecimal.valueOf(NOW.minusSeconds(90).toEpochMilli(), 3).toPlainString()
                + "\n"));
        assertTrue(response.getBody().contains("agentx_app_uptime_seconds 90\n"));
        assertTrue(Pattern.compile("(?m)^agentx_jvm_heap_used_bytes \\d+$")
            .matcher(response.getBody()).find());
        assertTrue(Pattern.compile("(?m)^agentx_jvm_heap_max_bytes [1-9]\\d*$")
            .matcher(response.getBody()).find());
        assertTrue(Pattern.compile("(?m)^agentx_jvm_threads_live [1-9]\\d*$")
            .matcher(response.getBody()).find());
        assertTrue(Pattern.compile("(?m)^agentx_jvm_threads_peak [1-9]\\d*$")
            .matcher(response.getBody()).find());
        assertTrue(Pattern.compile("(?m)^agentx_jvm_classes_loaded [1-9]\\d*$")
            .matcher(response.getBody()).find());
        assertTrue(Pattern.compile("(?m)^agentx_jvm_gc_collections_total \\d+$")
            .matcher(response.getBody()).find());
        assertTrue(Pattern.compile("(?m)^agentx_jvm_gc_collection_seconds_total \\d+\\.\\d{3}$")
            .matcher(response.getBody()).find());
        assertTrue(response.getBody().contains("agentx_metrics_generated_timestamp_seconds "));
    }
}
