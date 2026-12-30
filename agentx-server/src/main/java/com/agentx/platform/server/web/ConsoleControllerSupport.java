package com.agentx.platform.server.web;

import org.springframework.http.ResponseCookie;

import java.time.Duration;

final class ConsoleControllerSupport {

    private ConsoleControllerSupport() {
    }

    static ResponseCookie cookie(String name, String value, Duration ttl, boolean secure) {
        return ResponseCookie.from(name, value)
            .httpOnly(true)
            .sameSite("Strict")
            .path("/console")
            .maxAge(ttl)
            .secure(secure)
            .build();
    }

    static ResponseCookie clearCookie(String name, boolean secure) {
        return ResponseCookie.from(name, "")
            .httpOnly(true)
            .sameSite("Strict")
            .path("/console")
            .maxAge(Duration.ZERO)
            .secure(secure)
            .build();
    }

    /**
     * Short-lived browser binding cookie for a pending OIDC authorization
     * transaction. SameSite=Lax is required so the cookie is sent on the
     * cross-site redirect back from the IdP; the path is limited to the OIDC
     * endpoints and the cookie is always HttpOnly.
     */
    static ResponseCookie oidcBindingCookie(
        String name,
        String value,
        Duration ttl,
        boolean secure
    ) {
        return ResponseCookie.from(name, value)
            .httpOnly(true)
            .sameSite("Lax")
            .path("/console/api/auth/oidc")
            .maxAge(ttl)
            .secure(secure)
            .build();
    }
}
