package com.agentx.platform.core.audit;

import java.util.List;

/**
 * Aggregated counts over the scoped tool-call audit events matching a
 * summary query. It contains only counts and tool names, never arguments,
 * results, error text or model content.
 */
public record ToolCallAuditSummary(
    long totalEvents,
    long startedEvents,
    long completedEvents,
    long failedEvents,
    List<ToolCallAuditToolSummary> tools
) {

    public ToolCallAuditSummary {
        tools = List.copyOf(tools);
    }
}
