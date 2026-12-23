package com.agentx.platform.core.auth;

import java.time.Instant;
import java.util.Objects;

/**
 * Trusted caller identity resolved from a signed embed token.
 *
 * <p>Authorization is always evaluated on the server. Request bodies and model
 * tool arguments cannot supply or widen these values.</p>
 */
public record Principal(
    String tenantId,
    String workspaceId,
    String externalUserId,
    String agentId,
    String scope,
    Instant expiresAt
) {

    public Principal {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(externalUserId, "externalUserId");
        Objects.requireNonNull(agentId, "agentId");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }
}
