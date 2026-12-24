package com.agentx.platform.core.approval;

/**
 * Requested narrowing and keyset pagination for the approver pending queue.
 * Null fields mean unconstrained. Scope and the "other users only" rule are
 * never part of this query: they come from the authenticated principal and
 * the fixed queue semantics.
 */
public record PendingApprovalQuery(
    String toolName,
    String externalUserId,
    String cursor,
    Integer limit
) {

    public static PendingApprovalQuery firstPage(Integer limit) {
        return new PendingApprovalQuery(null, null, null, limit);
    }
}
