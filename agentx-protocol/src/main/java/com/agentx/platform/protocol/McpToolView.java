package com.agentx.platform.protocol;

/**
 * Admin-only read-only view of one published MCP tool entry.
 */
public record McpToolView(String serverName, String toolName, boolean readOnly) {
}
