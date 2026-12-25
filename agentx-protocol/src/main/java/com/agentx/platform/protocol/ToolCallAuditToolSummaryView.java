package com.agentx.platform.protocol;

/**
 * Public per-tool aggregate of tool-call lifecycle events. It contains only
 * counts, never arguments, results, error text or model content.
 */
public record ToolCallAuditToolSummaryView(
    String toolName,
    long totalEvents,
    long startedEvents,
    long completedEvents,
    long failedEvents
) {
}
