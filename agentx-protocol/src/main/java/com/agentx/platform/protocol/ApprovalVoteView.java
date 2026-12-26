package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Read-only public view of one quorum approver vote. Access follows the same
 * run/approval visibility rules as ToolApprovalView.
 */
public record ApprovalVoteView(
    String approverExternalUserId,
    Instant decidedAt,
    String reason
) {
}
