package com.agentx.platform.server.audit;

import java.time.Duration;
import java.util.Objects;

/**
 * Validated scope/timing for automatic SIEM delivery. The scope is fixed
 * admin configuration; the scheduler derives a service principal with the
 * auditor role for exactly that tenant/workspace/agent.
 */
public record AuditSiemScheduleSettings(
    String tenantId,
    String workspaceId,
    String agentId,
    Duration interval,
    Duration lease
) {

    public AuditSiemScheduleSettings {
        requireScopeValue("tenant-id", tenantId);
        requireScopeValue("workspace-id", workspaceId);
        requireScopeValue("agent-id", agentId);
        Objects.requireNonNull(interval, "interval");
        Objects.requireNonNull(lease, "lease");
        if (interval.toMillis() < 1000 || interval.toMillis() > 86_400_000L) {
            throw new IllegalArgumentException(
                "agentx.audit.siem.schedule.interval-ms must be between 1000 and 86400000");
        }
        if (lease.isZero() || lease.isNegative()) {
            throw new IllegalArgumentException(
                "agentx.audit.siem.schedule lease must be positive");
        }
    }

    private static void requireScopeValue(String name, String value) {
        if (value == null || value.isBlank() || value.length() > 128) {
            throw new IllegalArgumentException(
                "agentx.audit.siem.schedule." + name
                    + " is required (1..128 characters) when scheduling is enabled");
        }
    }
}
