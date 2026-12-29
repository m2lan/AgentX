package com.agentx.platform.core.agent;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence port for agent definitions and immutable published versions.
 * Implementations must make draft revision checks and version numbering
 * atomic; a published version is never updated or deleted.
 */
public interface AgentDefinitionStore {

    AgentRecord create(AgentRecord initial);

    Optional<AgentRecord> find(String tenantId, String workspaceId, String agentId);

    /**
     * Lists records in (updatedAt DESC, agentId DESC) keyset order.
     */
    List<AgentRecord> list(
        String tenantId,
        String workspaceId,
        Instant beforeUpdatedAt,
        String beforeAgentId,
        int limit
    );

    Optional<AgentVersion> latestVersion(String tenantId, String workspaceId, String agentId);

    Optional<AgentVersion> findVersion(
        String tenantId,
        String workspaceId,
        String agentId,
        long version
    );

    List<AgentVersion> versions(String tenantId, String workspaceId, String agentId);

    /**
     * Conditionally saves the draft when the stored revision equals
     * {@code expectedRevision}. Returns the updated record or throws
     * NOT_FOUND/CONFLICT.
     */
    AgentRecord updateDraft(
        String tenantId,
        String workspaceId,
        String agentId,
        long expectedRevision,
        AgentDraftInput input,
        Instant now,
        String actor
    );

    /**
     * In one transaction verifies the draft revision, assigns the next version
     * and appends an immutable snapshot. Returns the new version or throws
     * NOT_FOUND/CONFLICT.
     */
    AgentVersion publish(
        String tenantId,
        String workspaceId,
        String agentId,
        long expectedRevision,
        Instant now,
        String actor
    );

    /**
     * Conditionally changes lifecycle status. Same-status calls are
     * idempotent; unknown agents throw NOT_FOUND.
     */
    default AgentRecord updateStatus(
        String tenantId,
        String workspaceId,
        String agentId,
        AgentStatus status,
        Instant now,
        String actor
    ) {
        throw new UnsupportedOperationException(
            "Agent lifecycle status is not supported by this store");
    }
}
