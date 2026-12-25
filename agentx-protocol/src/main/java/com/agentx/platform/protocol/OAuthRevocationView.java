package com.agentx.platform.protocol;

/**
 * Result of revoking the cached access token of one configured OAuth client.
 */
public record OAuthRevocationView(
    String client,
    boolean revoked
) {
}
