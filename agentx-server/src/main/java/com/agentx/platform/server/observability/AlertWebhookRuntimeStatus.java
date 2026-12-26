package com.agentx.platform.server.observability;

import java.time.Instant;

/**
 * In-memory state of the latest optional alert webhook scheduler tick.
 * This is not durable delivery history and never contains alert payload data.
 */
public record AlertWebhookRuntimeStatus(
    Instant lastAttemptAt,
    Instant lastSuccessAt,
    Instant lastFailureAt,
    String lastError,
    boolean lastDelivered,
    int lastAlerts
) {
}
