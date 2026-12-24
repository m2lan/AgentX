package com.agentx.platform.core.audit;

import java.util.List;

/**
 * Read port for tenant/workspace/agent-scoped connector tool-call audit.
 */
@FunctionalInterface
public interface AuditStore {

    /**
     * Returns tool lifecycle events from runs in the given scope, newest first,
     * bounded by {@code limit}.
     */
    List<ToolCallAudit> findToolCalls(
        String tenantId,
        String workspaceId,
        String agentId,
        int limit
    );
}
