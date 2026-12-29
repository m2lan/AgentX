package com.agentx.platform.core.policy;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence port for versioned workspace connector-access policies.
 */
public interface ConnectorAccessPolicyVersionStore {

    Optional<ConnectorAccessPolicyState> findState(String tenantId, String workspaceId);

    Optional<ConnectorAccessPolicyVersion> findVersion(
        String tenantId,
        String workspaceId,
        long version
    );

    List<ConnectorAccessPolicyVersion> versions(String tenantId, String workspaceId);

    /**
     * Creates a revision-1 draft when no row exists and {@code expectedRevision}
     * is zero, otherwise conditionally updates the existing draft.
     */
    ConnectorAccessPolicyState updateDraft(
        String tenantId,
        String workspaceId,
        long expectedRevision,
        ConnectorAccessPolicyDefinition definition,
        Instant now,
        String actor
    );

    /**
     * Atomically validates draft revision, assigns the next version and
     * appends an immutable snapshot.
     */
    ConnectorAccessPolicyVersion publish(
        String tenantId,
        String workspaceId,
        long expectedRevision,
        Instant now,
        String actor
    );

    /**
     * Publishes a copy of an old immutable version as the next version, only
     * when the caller observed {@code expectedPublishedVersion}.
     */
    ConnectorAccessPolicyVersion rollback(
        String tenantId,
        String workspaceId,
        long targetVersion,
        Long expectedPublishedVersion,
        Instant now,
        String actor
    );

    /**
     * Returns the definition that is currently published for this scope, used
     * by the layered runtime gate. Empty means no dynamic restriction.
     */
    Optional<ConnectorAccessPolicyDefinition> findPublishedDefinition(
        String tenantId,
        String workspaceId
    );
}
