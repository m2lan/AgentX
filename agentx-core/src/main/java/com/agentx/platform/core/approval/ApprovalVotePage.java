package com.agentx.platform.core.approval;

import java.util.List;

/**
 * One page of approval votes in (decidedAt ASC, approverExternalUserId ASC)
 * order and the opaque keyset cursor for the next page when truncated.
 */
public record ApprovalVotePage(List<ApprovalVote> items, String nextCursor) {
}
