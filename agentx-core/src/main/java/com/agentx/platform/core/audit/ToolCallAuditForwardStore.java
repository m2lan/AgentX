package com.agentx.platform.core.audit;

import java.util.List;

/**
 * Read port for automatic SIEM delivery. Unlike the public newest-first audit
 * cursor, this walks the same scoped tool-call events in ascending
 * {@code (occurredAt, sequence, runId)} order so a durable delivery cursor
 * advances as new audit rows arrive.
 */
@FunctionalInterface
public interface ToolCallAuditForwardStore {

    /**
     * Returns scoped tool lifecycle events strictly after {@code after} in
     * ascending order. The scope is authority and must filter every row.
     */
    List<ToolCallAudit> findToolCallsAscending(
        String tenantId,
        String workspaceId,
        String agentId,
        ToolCallAuditCursor after,
        int limit
    );
}
