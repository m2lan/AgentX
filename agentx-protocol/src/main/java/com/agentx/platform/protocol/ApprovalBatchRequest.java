package com.agentx.platform.protocol;

import java.util.List;

/**
 * Request body for the bounded batch decision endpoint. Items are applied in
 * order and independently; a malformed batch is rejected as a whole.
 */
public record ApprovalBatchRequest(
    List<ApprovalBatchDecision> decisions
) {
}
