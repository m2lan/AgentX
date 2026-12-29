package com.agentx.platform.server.console;

import com.agentx.platform.core.console.ConsoleSessionKind;

import java.util.Set;

/**
 * Result of a successful console credential authentication. This is an
 * extension point for future OIDC/SSO adapters.
 */
public record ConsoleIdentity(
    ConsoleSessionKind kind,
    String username,
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId,
    Set<String> roles
) {
    public ConsoleIdentity {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        agentId = agentId == null ? "" : agentId;
        externalUserId = externalUserId == null ? "" : externalUserId;
    }
}
