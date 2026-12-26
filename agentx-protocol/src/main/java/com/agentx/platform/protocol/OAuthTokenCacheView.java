package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.List;

/**
 * Admin-only read-only metadata of the shared OAuth client token cache.
 */
public record OAuthTokenCacheView(
    boolean enabled,
    int clientCount,
    int cachedClientCount,
    List<Client> clients
) {

    public record Client(
        String name,
        boolean cached,
        Instant expiresAt,
        Instant refreshAt
    ) {
    }
}
