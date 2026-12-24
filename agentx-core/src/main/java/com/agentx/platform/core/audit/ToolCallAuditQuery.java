package com.agentx.platform.core.audit;

import java.time.Instant;

/**
 * Requested narrowing and pagination for a tool-call audit query. All fields
 * except {@code limit} are optional; null means "unconstrained".
 */
public record ToolCallAuditQuery(
    String runId,
    String externalUserId,
    String toolName,
    String eventType,
    Instant from,
    Instant to,
    String cursor,
    Integer limit
) {

    public static ToolCallAuditQuery firstPage(Integer limit) {
        return new ToolCallAuditQuery(null, null, null, null, null, null, null, limit);
    }
}
