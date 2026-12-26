package com.agentx.platform.connector.mcp;

/**
 * Counts from one successful explicit MCP catalog refresh.
 */
public record McpRefreshResult(int servers, int readOnlyTools, int writeTools) {
}
