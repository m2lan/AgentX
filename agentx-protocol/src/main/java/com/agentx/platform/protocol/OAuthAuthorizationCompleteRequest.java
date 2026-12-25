package com.agentx.platform.protocol;

/**
 * Code and state returned to the host's registered redirect URI by the OAuth
 * provider. The host sends them back with the same embed bearer token.
 */
public record OAuthAuthorizationCompleteRequest(
    String state,
    String code
) {
}
