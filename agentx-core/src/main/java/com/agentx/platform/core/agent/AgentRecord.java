package com.agentx.platform.core.agent;

import java.time.Instant;
import java.util.Objects;

/**
 * Stored agent definition: current draft plus counters referencing immutable
 * published versions. Same agentId may exist independently in other scopes.
 */
public record AgentRecord(
    String tenantId,
    String workspaceId,
    String agentId,
    AgentDraft draft,
    long latestVersion,
    Long publishedVersion,
    long publishedRevision,
    Instant createdAt,
    String createdBy,
    AgentStatus status
) {

    public AgentRecord {
        Objects.requireNonNull(status, "status");
    }

    /**
     * Backward-compatible constructor for legacy callers/tests; new agents are
     * ACTIVE by default.
     */
    public AgentRecord(
        String tenantId,
        String workspaceId,
        String agentId,
        AgentDraft draft,
        long latestVersion,
        Long publishedVersion,
        long publishedRevision,
        Instant createdAt,
        String createdBy
    ) {
        this(tenantId, workspaceId, agentId, draft, latestVersion, publishedVersion,
            publishedRevision, createdAt, createdBy, AgentStatus.ACTIVE);
    }

    public boolean hasUnpublishedChanges() {
        return publishedVersion != null && draft.revision() != publishedRevision;
    }

    public boolean archived() {
        return status == AgentStatus.ARCHIVED;
    }
}
