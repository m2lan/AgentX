package com.agentx.platform.protocol;

import java.util.List;

/**
 * Admin-only aggregate OAuth user connection counts by provider. Contains no
 * principal identifiers or token data.
 */
public record OAuthUserConnectionSummaryView(
    boolean enabled,
    long totalConnections,
    List<ProviderCount> providers
) {

    public record ProviderCount(
        String provider,
        long connections
    ) {
    }
}
