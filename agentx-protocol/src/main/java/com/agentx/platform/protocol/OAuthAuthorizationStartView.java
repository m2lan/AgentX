package com.agentx.platform.protocol;

import java.time.Instant;

/**
 * Host-mediated OAuth authorization-code start response. The URL carries the
 * public PKCE challenge and state; the server-side verifier is never returned.
 */
public record OAuthAuthorizationStartView(
    String provider,
    String authorizationUrl,
    String state,
    Instant expiresAt
) {
}
