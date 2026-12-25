package com.agentx.platform.protocol;

/**
 * One requested decision in a batch. {@code decision} is the wire spelling
 * {@code approve} or {@code reject}.
 */
public record ApprovalBatchDecision(
    String runId,
    String approvalId,
    String decision,
    String reason
) {

    public ApprovalBatchDecision(String runId, String approvalId, String decision) {
        this(runId, approvalId, decision, null);
    }
}
