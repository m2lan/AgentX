package com.agentx.platform.protocol;

/**
 * Admin-only read-only configuration snapshot for alert thresholds and
 * webhook scheduling. Never includes webhook URL, bearer token or alert data.
 */
public record AlertConfigurationView(
    Long failedRunsThreshold,
    Long failedToolEventsThreshold,
    Long pendingApprovalsThreshold,
    boolean webhookEnabled,
    boolean webhookUrlConfigured,
    long webhookRequestTimeoutMs,
    boolean webhookScheduleEnabled,
    long webhookScheduleIntervalMs
) {
}
