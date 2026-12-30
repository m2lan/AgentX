package com.agentx.platform.core.console;

import java.time.Instant;
import java.util.Objects;

/**
 * One pending OIDC Authorization Code transaction. The state and browser
 * binding are represented only by their SHA-256 hex digests; the raw values
 * live solely in the IdP redirect and in the browser binding cookie. ID
 * Tokens and Access Tokens are never part of this model or its persistence.
 */
public record OidcAuthState(
    String stateSha256,
    String nonce,
    String codeVerifier,
    String redirectUri,
    String browserBindingSha256,
    Instant expiresAt
) {

    public OidcAuthState {
        stateSha256 = requireText(stateSha256, "stateSha256");
        nonce = requireText(nonce, "nonce");
        codeVerifier = requireText(codeVerifier, "codeVerifier");
        redirectUri = requireText(redirectUri, "redirectUri");
        browserBindingSha256 = requireText(browserBindingSha256, "browserBindingSha256");
        expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }
}
