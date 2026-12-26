package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Metadata-only status of the MCP catalog refresh state.
 */
public record McpRefreshStatusView(
    int servers,
    int readOnlyTools,
    int writeTools,
    Instant lastAttemptAt,
    Instant lastSuccessAt,
    Instant lastFailureAt,
    String lastError
) {
}
