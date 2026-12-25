package com.agentx.platform.protocol;

/**
 * One ordered result item. Successful items carry the same approval view as
 * a single decision; failed items carry a safe error view and no approval
 * arguments.
 */
public record ApprovalBatchResultView(
    int index,
    boolean ok,
    ToolApprovalView approval,
    ErrorView error
) {
}
