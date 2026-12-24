package com.agentx.platform.core.audit;

import java.util.List;

/**
 * Read port for tenant/workspace/agent-scoped connector tool-call audit.
 */
@FunctionalInterface
public interface AuditStore {

    /**
     * Returns tool lifecycle events from runs in the given scope, newest first,
     * narrowed by {@code filter} and strictly after the optional keyset
     * {@code after} position. At most {@code limit} rows are returned.
     *
     * <p>{@code filter} and {@code after} are never authority: the store must
     * still apply the supplied scope to every row.</p>
     */
    List<ToolCallAudit> findToolCalls(
        String tenantId,
        String workspaceId,
        String agentId,
        ToolCallAuditFilter filter,
        ToolCallAuditCursor after,
        int limit
    );
}
