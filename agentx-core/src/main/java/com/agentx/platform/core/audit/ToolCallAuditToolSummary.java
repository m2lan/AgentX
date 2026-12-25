package com.agentx.platform.core.audit;

/**
 * Counts of tool-call lifecycle events for one tool name. It contains no
 * arguments, results, error text or model content.
 */
public record ToolCallAuditToolSummary(
    String toolName,
    long totalEvents,
    long startedEvents,
    long completedEvents,
    long failedEvents
) {
}
