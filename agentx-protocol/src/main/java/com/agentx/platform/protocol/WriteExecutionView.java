package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Read-only public view of one write-tool execution ledger row. It never
 * contains tool arguments, request headers, credentials or upstream response
 * bodies; only a digest of the safe receipt is exposed.
 */
public record WriteExecutionView(
    String executionId,
    String approvalId,
    String runId,
    String toolCallId,
    String toolName,
    String status,
    String idempotencyKey,
    String receiptDigest,
    String failureClass,
    int attemptCount,
    Instant createdAt,
    Instant updatedAt,
    Instant finishedAt,
    String resolvedBy,
    Instant resolvedAt,
    String resolutionNote
) {
}
