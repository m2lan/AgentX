package com.agentx.platform.core.audit;

import java.time.Instant;

/**
 * Narrowing for a scoped tool-call audit summary. Unlike the list query there
 * is no cursor or limit: all matching rows in the required closed/open time
 * window are counted.
 */
public record ToolCallAuditSummaryQuery(
    String runId,
    String externalUserId,
    String toolName,
    String eventType,
    Instant from,
    Instant to
) {
}
