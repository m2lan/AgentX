package com.agentx.platform.core.run;

import java.time.Instant;
import java.util.Set;

/**
 * Run aggregate. {@code agentVersion} is the immutable published agent version
 * pinned at enqueue time; null identifies a legacy unmanaged run that uses the
 * host's global configuration. It must never be changed after creation.
 */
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
    Set<String> roles,
    Long agentVersion
) {

    public AgentRun {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        if (agentVersion != null && agentVersion < 1) {
            throw new IllegalArgumentException("agentVersion must be positive");
        }
    }

    /**
     * Compatibility constructor for runs pinned to no managed version.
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
        Instant completedAt,
        Set<String> roles
    ) {
        this(
            runId, sessionId, tenantId, workspaceId, externalUserId, agentId, input, status,
            reply, error, createdAt, completedAt, roles, null);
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
            reply, error, createdAt, completedAt, Set.of(), null);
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
            roles,
            agentVersion
        );
    }
}
