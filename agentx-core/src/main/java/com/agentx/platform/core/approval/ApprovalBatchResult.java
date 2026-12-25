package com.agentx.platform.core.approval;

/**
 * Result for one input item of a batch decision. Exactly one of
 * {@code approval} and {@code errorCode}/{@code errorMessage} is present.
 * Items are applied independently, so a failure does not roll back other
 * items that already won their conditional state transition.
 */
public record ApprovalBatchResult(
    int index,
    ToolApproval approval,
    String errorCode,
    String errorMessage
) {

    public boolean ok() {
        return approval != null;
    }
}
