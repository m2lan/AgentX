package com.agentx.platform.protocol;

import java.util.List;

/**
 * Admin-only read-only OAuth client/provider catalog. Contains configured
 * names, scopes and tool allowlists but never secrets, client IDs or URIs.
 */
public record OAuthConfigurationView(
    boolean sharedClientsEnabled,
    List<SharedOAuthClient> sharedClients,
    boolean userAuthorizationEnabled,
    List<UserOAuthProvider> userProviders
) {

    public record SharedOAuthClient(
        String name,
        List<String> allowedTools,
        List<String> scopes,
        boolean tokenUriConfigured,
        boolean revocationUriConfigured,
        long expirySkewSeconds,
        long requestTimeoutMs
    ) {
    }

    public record UserOAuthProvider(
        String name,
        List<String> allowedTools,
        List<String> scopes,
        boolean authorizationUriConfigured,
        boolean tokenUriConfigured,
        boolean revocationUriConfigured,
        boolean redirectUriConfigured,
        long expirySkewSeconds,
        long requestTimeoutMs
    ) {
    }
}
