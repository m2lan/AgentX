package com.agentx.platform.protocol;

/**
 * Admin-only read-only view of MCP refresh scheduler configuration.
 */
public record McpScheduleView(
    boolean mcpEnabled,
    boolean refreshEnabled,
    long refreshIntervalMs,
    boolean schedulerPresent
) {
}
