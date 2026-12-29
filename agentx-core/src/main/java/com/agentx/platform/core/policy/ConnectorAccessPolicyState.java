package com.agentx.platform.core.policy;

import java.time.Instant;
import java.util.Objects;

/**
 * Mutable draft and published counters for one tenant/workspace access policy.
 */
public record ConnectorAccessPolicyState(
    String tenantId,
    String workspaceId,
    ConnectorAccessPolicyDefinition draft,
    long revision,
    long latestVersion,
    Long publishedVersion,
    long publishedRevision,
    Instant updatedAt,
    String updatedBy
) {

    public ConnectorAccessPolicyState {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(draft, "draft");
        Objects.requireNonNull(updatedAt, "updatedAt");
        Objects.requireNonNull(updatedBy, "updatedBy");
        if (revision < 1 || latestVersion < 0 || publishedRevision < 0) {
            throw new IllegalArgumentException("Policy counters are invalid");
        }
        if (publishedVersion != null && publishedVersion < 1) {
            throw new IllegalArgumentException("publishedVersion must be positive");
        }
    }

    public boolean hasUnpublishedChanges() {
        return publishedVersion != null && revision != publishedRevision;
    }
}
