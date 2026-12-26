package com.agentx.platform.server.web;

import com.agentx.platform.core.metrics.RuntimeMetricsSnapshot;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeMetricsPrometheusTest {

    @Test
    void rendersStablePrometheusTextAndEscapesLabelValues() {
        Map<String, Long> runs = new LinkedHashMap<>();
        runs.put("z\nstatus", 2L);
        runs.put("a\"b\\c", 1L);
        Map<String, Long> events = new LinkedHashMap<>();
        events.put("tool.call.failed", 4L);
        Map<String, BigDecimal> costs = new LinkedHashMap<>();
        costs.put("USD", new BigDecimal("1.250000000000"));
        costs.put("CNY", new BigDecimal("0.50"));
        RuntimeMetricsSnapshot snapshot = new RuntimeMetricsSnapshot(
            runs, events, Map.of(), 7, 8, 9, costs, 10, 11, 12);
        Instant generatedAt = Instant.parse("2026-12-25T08:00:00Z");

        String body = RuntimeMetricsPrometheus.render(
            snapshot, generatedAt, "0.123.0-SNAPSHOT");

        assertTrue(body.endsWith("\n"));
        assertTrue(body.contains("# TYPE agentx_runs gauge\n"));
        assertTrue(body.contains("agentx_runs{status=\"a\\\"b\\\\c\"} 1\n"));
        assertTrue(body.contains("agentx_runs{status=\"z\\nstatus\"} 2\n"));
        assertTrue(body.indexOf("status=\"a") < body.indexOf("status=\"z"));
        assertTrue(body.contains("agentx_tool_events{event_type=\"tool.call.failed\"} 4\n"));
        assertTrue(body.contains("agentx_cost_used_total{currency=\"CNY\"} 0.50\n"));
        assertTrue(body.contains("agentx_sessions 7\n"));
        assertTrue(body.contains("agentx_run_starts_used_total 8\n"));
        assertTrue(body.contains("agentx_tokens_used_total 9\n"));
        assertTrue(body.contains("agentx_oauth_connections 11\n"));
        assertTrue(body.contains("agentx_oauth_state_rows 12\n"));
        assertTrue(body.contains("agentx_app_info{version=\"0.123.0-SNAPSHOT\"} 1\n"));
        assertTrue(body.contains("agentx_metrics_generated_timestamp_seconds "
            + BigDecimal.valueOf(generatedAt.toEpochMilli(), 3).toPlainString() + "\n"));
        assertFalse(body.contains("alice"));
    }
}
