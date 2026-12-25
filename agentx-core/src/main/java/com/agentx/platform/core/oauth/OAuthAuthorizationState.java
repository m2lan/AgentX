package com.agentx.platform.core.oauth;

import java.time.Instant;

/**
 * One short-lived, single-use authorization-code flow state bound to the
 * server-resolved principal. The PKCE verifier is server-side secret material
 * and must never be returned to a client or logged.
 */
public record OAuthAuthorizationState(
    String state,
    String provider,
    String tenantId,
    String workspaceId,
    String agentId,
    String externalUserId,
    String redirectUri,
    String codeVerifier,
    Instant expiresAt,
    Instant createdAt
) {
}
