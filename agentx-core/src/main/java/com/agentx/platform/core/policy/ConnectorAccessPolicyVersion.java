package com.agentx.platform.core.policy;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable published access-policy snapshot.
 */
public record ConnectorAccessPolicyVersion(
    long version,
    long sourceRevision,
    ConnectorAccessPolicyDefinition definition,
    Instant publishedAt,
    String publishedBy
) {

    public ConnectorAccessPolicyVersion {
        if (version < 1 || sourceRevision < 1) {
            throw new IllegalArgumentException("Policy version numbers must be positive");
        }
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(publishedAt, "publishedAt");
        if (publishedBy == null || publishedBy.isBlank()) {
            throw new IllegalArgumentException("publishedBy must not be blank");
        }
    }
}
