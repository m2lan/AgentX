package com.agentx.platform.protocol;

import java.util.List;

/**
 * Public aggregate of scoped tool-call audit events. Tool groups are ordered
 * by total events descending and then by tool name ascending.
 */
public record ToolCallAuditSummaryView(
    long totalEvents,
    long startedEvents,
    long completedEvents,
    long failedEvents,
    List<ToolCallAuditToolSummaryView> tools
) {
}
