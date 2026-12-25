package com.agentx.platform.core.approval;

/**
 * One requested decision inside a batch. The decision is applied with the
 * same authorization and conditional-transition rules as the single-decision
 * path; batching is only an input grouping, not a broader permission.
 */
public record ApprovalDecision(
    String runId,
    String approvalId,
    boolean approve,
    String reason
) {

    public ApprovalDecision(String runId, String approvalId, boolean approve) {
        this(runId, approvalId, approve, null);
    }
}
