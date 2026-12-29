package com.agentx.platform.core.console;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * Server-side console session. Only the opaque token is held by the browser;
 * credentials are never part of this record.
 */
public record ConsoleSession(
    String sessionId,
    ConsoleSessionKind kind,
    String username,
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId,
    Set<String> roles,
    String csrfToken,
    Instant createdAt,
    Instant expiresAt
) {

    public ConsoleSession {
        requireText(sessionId, "sessionId");
        Objects.requireNonNull(kind, "kind");
        requireText(username, "username");
        requireText(tenantId, "tenantId");
        requireText(workspaceId, "workspaceId");
        requireText(csrfToken, "csrfToken");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        agentId = agentId == null ? "" : agentId;
        externalUserId = externalUserId == null ? "" : externalUserId;
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
