package com.agentx.platform.connector.mcp;

/**
 * One currently published MCP tool entry. Only names and the administrator
 * configured classification; no schema, description or invocation result.
 */
public record McpToolCatalogEntry(String serverName, String toolName, boolean readOnly) {
}
