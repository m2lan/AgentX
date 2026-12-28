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
}
