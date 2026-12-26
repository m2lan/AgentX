package com.agentx.platform.core.approval;

import java.time.Instant;

/**
 * One recorded quorum approver vote. The external user id is an approver
 * identity within the run scope; reason is optional plain text.
 */
public record ApprovalVote(
    String approverExternalUserId,
    Instant decidedAt,
    String reason
) {
}
