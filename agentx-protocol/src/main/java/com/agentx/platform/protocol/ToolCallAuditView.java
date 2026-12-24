package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Public audit record for one tool-call lifecycle event. It intentionally has
 * no tool arguments, results or model text.
 */
public record ToolCallAuditView(
    String runId,
    String externalUserId,
    String toolCallId,
    String toolName,
    String eventType,
    long sequence,
    Instant occurredAt
) {
}
