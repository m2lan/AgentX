package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Admin-only read-only view of the optional alert webhook scheduler's latest
 * in-memory tick.
 */
public record AlertWebhookRuntimeStatusView(
    boolean webhookEnabled,
    boolean scheduleEnabled,
    boolean schedulerPresent,
    Instant lastAttemptAt,
    Instant lastSuccessAt,
    Instant lastFailureAt,
    String lastError,
    boolean lastDelivered,
    int lastAlerts
) {
}
