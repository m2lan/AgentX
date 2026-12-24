package com.agentx.platform.protocol;

import java.util.List;

/**
 * Called by a trusted host backend, never directly by a browser.
 */
public record CreateEmbedTokenRequest(
    String tenantId,
    String workspaceId,
    String externalUserId,
    String agentId,
    Integer ttlSeconds,
    List<String> roles
) {
}
