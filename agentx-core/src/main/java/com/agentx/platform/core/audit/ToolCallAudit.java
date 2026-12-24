package com.agentx.platform.core.audit;

import java.time.Instant;

/**
 * A single durable tool-call lifecycle event exposed to scoped auditors. It
 * contains only call metadata: never arguments, tool results, model text or
 * approval details.
 */
public record ToolCallAudit(
    String runId,
    String externalUserId,
    String toolCallId,
    String toolName,
    String eventType,
    long sequence,
    Instant occurredAt
) {
}
