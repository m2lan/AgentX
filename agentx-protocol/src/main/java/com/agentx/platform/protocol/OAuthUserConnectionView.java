package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Safe per-principal OAuth connection status. Tokens are never included.
 */
public record OAuthUserConnectionView(
    String provider,
    boolean connected,
    Instant expiresAt,
    Instant updatedAt
) {
}
