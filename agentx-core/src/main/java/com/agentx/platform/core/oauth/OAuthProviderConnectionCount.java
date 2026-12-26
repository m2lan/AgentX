package com.agentx.platform.core.oauth;

/**
 * Aggregate count of stored OAuth user connections for one provider. Contains
 * no principal or token data.
 */
public record OAuthProviderConnectionCount(
    String provider,
    long connections
) {
}
