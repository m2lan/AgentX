package com.agentx.platform.core.run;

import java.time.Instant;
import java.util.Set;

public record AgentRun(
    String runId,
    String sessionId,
    String tenantId,
    String workspaceId,
    String externalUserId,
    String agentId,
    String input,
    RunStatus status,
    String reply,
    String error,
    Instant createdAt,
    Instant completedAt,
    Set<String> roles
) {

    public AgentRun {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    /**
     * Compatibility constructor for runs without optional role claims.
     */
    public AgentRun(
        String runId,
        String sessionId,
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        String input,
        RunStatus status,
        String reply,
        String error,
        Instant createdAt,
        Instant completedAt
    ) {
        this(
            runId, sessionId, tenantId, workspaceId, externalUserId, agentId, input, status,
            reply, error, createdAt, completedAt, Set.of());
    }

    public AgentRun withStatus(RunStatus newStatus, String newReply, String newError, Instant completionTime) {
        return new AgentRun(
            runId,
            sessionId,
            tenantId,
            workspaceId,
            externalUserId,
            agentId,
            input,
            newStatus,
            newReply,
            newError,
            createdAt,
            completionTime,
            roles
        );
    }
}
