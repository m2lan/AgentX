package com.agentx.platform.core.execution;

/**
 * Requested filtering and keyset pagination for the execution ledger. Null
 * fields mean unconstrained. Scope and role rules never come from this query;
 * they are derived from the authenticated principal.
 */
public record WriteExecutionQuery(
    WriteExecutionStatus status,
    String toolName,
    String runId,
    String cursor,
    Integer limit
) {

    public static WriteExecutionQuery firstPage(Integer limit) {
        return new WriteExecutionQuery(null, null, null, null, limit);
    }
}
