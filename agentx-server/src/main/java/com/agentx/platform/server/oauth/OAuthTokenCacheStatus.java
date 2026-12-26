package com.agentx.platform.server.oauth;

import java.time.Instant;

/**
 * In-memory OAuth shared-client token cache metadata. Never contains token
 * values or credentials.
 */
public record OAuthTokenCacheStatus(
    String clientName,
    boolean cached,
    Instant expiresAt,
    Instant refreshAt
) {
}
