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

    /**
     * Counts tool lifecycle events in the given scope narrowed by
     * {@code filter}, grouped by event type and tool name. The default
     * implementation pages through {@link #findToolCalls} so simple stores do
     * not need a second query; JDBC adapters may override it with a single
     * streaming scan.
     *
     * <p>Like {@code findToolCalls}, scope is authority and {@code filter}
     * can only narrow it. The caller is responsible for bounding the time
     * window before calling this read port.</p>
     */
    default ToolCallAuditSummary summarizeToolCalls(
        String tenantId,
        String workspaceId,
        String agentId,
        ToolCallAuditFilter filter
    ) {
        int pageSize = 500;
        ToolCallAuditSummaryAccumulator accumulator = new ToolCallAuditSummaryAccumulator();
        ToolCallAuditCursor after = null;
        while (true) {
            List<ToolCallAudit> page = findToolCalls(
                tenantId, workspaceId, agentId, filter, after, pageSize);
            for (ToolCallAudit audit : page) {
                accumulator.add(audit.eventType(), audit.toolName());
            }
            if (page.size() < pageSize) {
                return accumulator.finish();
            }
            ToolCallAudit last = page.get(page.size() - 1);
            after = new ToolCallAuditCursor(last.occurredAt(), last.sequence(), last.runId());
        }
    }

    /**
     * Counts tool lifecycle events across all scopes, narrowed only by
     * {@code filter}. This is an admin-only global read; callers must enforce
     * the required time window before invoking it. Stores that cannot offer a
     * global aggregate safely reject the call.
     */
    default ToolCallAuditSummary summarizeAllToolCalls(ToolCallAuditFilter filter) {
        throw new UnsupportedOperationException("Global tool-call summary is not supported");
    }

    /**
     * Returns global newest-first tool lifecycle metadata, narrowed by
     * {@code filter} and strictly after the optional keyset position.
     * Stores that cannot offer a safe global page reject the call.
     */
    default List<ToolCallAudit> findToolCallsAll(
        ToolCallAuditFilter filter,
        ToolCallAuditCursor after,
        int limit
    ) {
        throw new UnsupportedOperationException("Global tool-call list is not supported");
    }
}
