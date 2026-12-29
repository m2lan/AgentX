package com.agentx.platform.protocol;

/**
 * Public console login configuration. It exposes only which login methods are
 * available and the SSO display name; issuer addresses, claim mappings, client
 * ids/secrets and JWKS details never leave the server.
 */
public record ConsoleAuthConfigView(
    boolean localEnabled,
    boolean oidcEnabled,
    String oidcDisplayName
) {
}
