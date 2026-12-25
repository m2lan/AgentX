package com.agentx.platform.core.oauth;

import java.time.Instant;

/**
 * Durable per-principal OAuth connection. Access and refresh tokens are held
 * only as authenticated ciphertext; callers never log this record.
 */
public record OAuthUserConnection(
    String provider,
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId,
    String accessTokenCiphertext,
    String refreshTokenCiphertext,
    Instant accessExpiresAt,
    String scopes,
    Instant connectedAt,
    Instant updatedAt
) {
}
