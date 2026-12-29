package com.agentx.platform.core.operations;

import java.time.Instant;

/**
 * Durable, metadata-only delivery health for one channel and scope. It never
 * contains webhook URLs, secrets or upstream response bodies.
 */
public record DeliveryStatus(
    String channel,
    String tenantId,
    String workspaceId,
    Instant lastAttemptAt,
    Instant lastSuccessAt,
    DeliveryOutcome lastStatus,
    int consecutiveFailures,
    DeliveryErrorCode lastErrorCode
) {
}
