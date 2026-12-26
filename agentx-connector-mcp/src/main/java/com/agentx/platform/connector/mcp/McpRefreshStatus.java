package com.agentx.platform.connector.mcp;

import java.time.Instant;

/**
 * Safe snapshot of the last MCP catalog refresh attempt. Counts describe the
 * currently published snapshot; no server/tool names or upstream text.
 */
public record McpRefreshStatus(
    int servers,
    int readOnlyTools,
    int writeTools,
    Instant lastAttemptAt,
    Instant lastSuccessAt,
    Instant lastFailureAt,
    String lastError
) {
}
