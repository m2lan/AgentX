package com.agentx.platform.server.observability;

import com.agentx.platform.core.metrics.RuntimeMetricsSnapshot;
import com.agentx.platform.core.metrics.RuntimeMetricsStore;
import com.agentx.platform.protocol.RuntimeAlertRuleView;
import com.agentx.platform.protocol.RuntimeAlertView;
import com.agentx.platform.server.config.AlertThresholdsProperties;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Evaluates a small fixed set of aggregate thresholds against a fresh
 * RuntimeMetricsSnapshot. No identities, arguments, event rows or alert
 * history are stored or returned.
 */
public final class RuntimeAlertEvaluator {

    private final RuntimeMetricsStore metrics;
    private final Long failedRunsThreshold;
    private final Long failedToolEventsThreshold;
    private final Long pendingApprovalsThreshold;

    public RuntimeAlertEvaluator(
        RuntimeMetricsStore metrics,
        AlertThresholdsProperties properties
    ) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        Objects.requireNonNull(properties, "properties");
        this.failedRunsThreshold = threshold(
            "failed-runs-threshold", properties.getFailedRunsThreshold());
        this.failedToolEventsThreshold = threshold(
            "failed-tool-events-threshold", properties.getFailedToolEventsThreshold());
        this.pendingApprovalsThreshold = threshold(
            "pending-approvals-threshold", properties.getPendingApprovalsThreshold());
    }

    public RuntimeAlertView evaluate(Clock clock) {
        RuntimeMetricsSnapshot snapshot = metrics.snapshot();
        List<RuntimeAlertRuleView> alerts = new ArrayList<>();
        rule(alerts, "failed-runs", snapshot.runsByStatus().getOrDefault("failed", 0L),
            failedRunsThreshold);
        rule(alerts, "failed-tool-events",
            snapshot.toolEventsByType().getOrDefault("tool.call.failed", 0L),
            failedToolEventsThreshold);
        rule(alerts, "pending-approvals",
            snapshot.approvalsByStatus().getOrDefault("pending", 0L),
            pendingApprovalsThreshold);
        return new RuntimeAlertView(Instant.now(clock), List.copyOf(alerts));
    }

    private static void rule(
        List<RuntimeAlertRuleView> alerts,
        String name,
        long value,
        Long threshold
    ) {
        if (threshold != null && value > threshold) {
            alerts.add(new RuntimeAlertRuleView(name, value, threshold));
        }
    }

    private static Long threshold(String name, Long value) {
        if (value != null && value < 0) {
            throw new IllegalArgumentException("agentx.alerts." + name + " must be >= 0 or empty");
        }
        return value;
    }
}
