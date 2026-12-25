package com.agentx.platform.core.policy;

import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ToolInvocationContext;

import java.util.Objects;
import java.util.Set;

/**
 * Server-resolved subject and tool attributes given to a
 * {@link ConnectorAccessPolicy}. Roles come from the run's captured token
 * snapshot, never from model arguments or request bodies.
 */
public record ConnectorToolAccess(
    String toolName,
    ToolAccessKind access,
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId,
    Set<String> roles,
    String runId,
    String sessionId
) {

    public ConnectorToolAccess {
        Objects.requireNonNull(toolName, "toolName");
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(agentId, "agentId");
        Objects.requireNonNull(externalUserId, "externalUserId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(sessionId, "sessionId");
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    public static ConnectorToolAccess from(
        RuntimeRequest request,
        String toolName,
        ToolAccessKind access
    ) {
        Objects.requireNonNull(request, "request");
        return new ConnectorToolAccess(
            toolName,
            access,
            request.tenantId(),
            request.workspaceId(),
            request.agentId(),
            request.externalUserId(),
            request.roles(),
            request.runId(),
            request.sessionId()
        );
    }

    public static ConnectorToolAccess from(
        ToolInvocationContext context,
        String toolName,
        ToolAccessKind access
    ) {
        Objects.requireNonNull(context, "context");
        return new ConnectorToolAccess(
            toolName,
            access,
            context.tenantId(),
            context.workspaceId(),
            context.agentId(),
            context.externalUserId(),
            context.roles(),
            context.runId(),
            context.sessionId()
        );
    }
}
