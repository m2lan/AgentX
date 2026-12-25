package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.Map;

/**
 * Owner-visible approval detail for a write-tool request.
 */
public record ToolApprovalView(
    String approvalId,
    String runId,
    String toolCallId,
    String toolName,
    Map<String, Object> arguments,
    String status,
    Instant createdAt,
    Instant decidedAt,
    String decidedBy,
    Instant completedAt,
    String error,
    String decisionReason,
    int approvalsReceived,
    int requiredApprovals
) {
}
