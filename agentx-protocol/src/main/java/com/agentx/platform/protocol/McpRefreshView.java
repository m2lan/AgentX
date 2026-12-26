package com.agentx.platform.protocol;

/**
 * Metadata-only result of the explicit admin MCP tool-catalog refresh.
 */
public record McpRefreshView(
    boolean refreshed,
    int servers,
    int readOnlyTools,
    int writeTools
) {
}
