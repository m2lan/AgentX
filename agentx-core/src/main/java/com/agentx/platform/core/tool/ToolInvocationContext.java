package com.agentx.platform.core.tool;

import java.util.Set;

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
    String agentId,
    Set<String> roles
) {

    public ToolInvocationContext {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    /**
     * Compatibility constructor for callers that do not carry a role
     * snapshot; it represents an empty role set, which fails role-gated
     * policy rules closed.
     */
    public ToolInvocationContext(
        String runId,
        String sessionId,
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId
    ) {
        this(runId, sessionId, tenantId, workspaceId, externalUserId, agentId, Set.of());
    }
}
