package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;

public record ConsoleSessionView(
    String username,
    String tenantId,
    String workspaceId,
    String csrfToken,
    Instant expiresAt,
    boolean approvalEntryAvailable,
    List<String> roles
) {
}
