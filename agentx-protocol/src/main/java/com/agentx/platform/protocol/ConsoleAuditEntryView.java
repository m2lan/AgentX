package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;

/**
 * Read-only console management audit entry. It contains identifiers and action
 * metadata only, never credentials, tokens, prompts or request bodies.
 */
public record ConsoleAuditEntryView(
    String auditId,
    String username,
    String tenantId,
    String workspaceId,
    List<String> roles,
    String action,
    String targetType,
    String targetId,
    String result,
    Instant occurredAt
) {
}
