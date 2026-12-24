package com.agentx.platform.core.auth;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * Trusted caller identity resolved from a signed embed token.
 *
 * <p>Authorization is always evaluated on the server. Request bodies and model
 * tool arguments cannot supply or widen these values.</p>
 *
 * <p>Roles are host-issued token claims (for example {@code approver}). They
 * are scoped by the same tenant/workspace/agent as the rest of the principal
 * and can never be changed by a request body or model argument.</p>
 */
public record Principal(
    String tenantId,
    String workspaceId,
    String externalUserId,
    String agentId,
    String scope,
    Instant expiresAt,
    Set<String> roles
) {

    public Principal {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(externalUserId, "externalUserId");
        Objects.requireNonNull(agentId, "agentId");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(expiresAt, "expiresAt");
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    /**
     * Compatibility constructor for principals without any roles.
     */
    public Principal(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        String scope,
        Instant expiresAt
    ) {
        this(tenantId, workspaceId, externalUserId, agentId, scope, expiresAt, Set.of());
    }
}
