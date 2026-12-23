package com.agentx.platform.core.tool;

/**
 * Authenticated execution scope for one tool call. Values come from the run
 * owned by the server, never from model arguments.
 */
public record ToolInvocationContext(
    String runId,
    String sessionId,
    String tenantId,
    String workspaceId,
    String externalUserId,
    String agentId
) {
}
