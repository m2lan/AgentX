package com.agentx.platform.core.console;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * One console administration action. The record deliberately contains only
 * identifiers, action names and a result code; it never stores passwords,
 * cookies, tokens, prompts, tool parameters or request bodies.
 */
public record AdminAuditEntry(
    String auditId,
    String username,
    String tenantId,
    String workspaceId,
    Set<String> roles,
    String action,
    String targetType,
    String targetId,
    String result,
    Instant occurredAt
) {

    public AdminAuditEntry {
        requireText(auditId, "auditId");
        requireText(username, "username");
        requireText(tenantId, "tenantId");
        requireText(workspaceId, "workspaceId");
        requireText(action, "action");
        requireText(targetType, "targetType");
        requireText(targetId, "targetId");
        requireText(result, "result");
        Objects.requireNonNull(occurredAt, "occurredAt");
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
