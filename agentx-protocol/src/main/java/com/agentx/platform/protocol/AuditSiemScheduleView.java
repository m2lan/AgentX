package com.agentx.platform.protocol;

/**
 * Admin-only read-only SIEM delivery/schedule configuration. Scope identifiers
 * and webhook URL/token values are reduced to configured booleans.
 */
public record AuditSiemScheduleView(
    boolean enabled,
    boolean scheduleEnabled,
    long intervalMs,
    int maxRows,
    long requestTimeoutMs,
    boolean webhookUrlConfigured,
    boolean tenantConfigured,
    boolean workspaceConfigured,
    boolean agentConfigured,
    boolean schedulerPresent
) {
}
