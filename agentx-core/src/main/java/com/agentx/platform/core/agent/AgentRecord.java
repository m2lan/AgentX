package com.agentx.platform.core.agent;

import java.time.Instant;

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
    String createdBy
) {

    public boolean hasUnpublishedChanges() {
        return publishedVersion != null && draft.revision() != publishedRevision;
    }
}
