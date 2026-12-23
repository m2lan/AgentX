package com.agentx.platform.protocol;

/**
 * Called by a trusted host backend, never directly by a browser.
 */
public record CreateEmbedTokenRequest(
    String tenantId,
    String workspaceId,
    String externalUserId,
    String agentId,
    Integer ttlSeconds
) {
}
