package com.agentx.platform.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Explicit browser-origin allowlist. Empty means no CORS configuration at all;
 * wildcards and paths are rejected because the embed API uses bearer tokens.
 */
@ConfigurationProperties(prefix = "agentx.cors")
public class CorsProperties {

    private List<String> allowedOrigins = new ArrayList<>();

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins == null ? new ArrayList<>() : allowedOrigins;
    }

    /**
     * Returns normalized exact origins (scheme + authority), dropping blank
     * defaults from environment placeholders. Throws on wildcard or malformed
     * values so a misconfigured allowlist fails at startup.
     */
    public List<String> normalizedAllowedOrigins() {
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : allowedOrigins) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String value = raw.trim();
            if (value.contains("*")) {
                throw new IllegalArgumentException(
                    "agentx.cors.allowed-origins must list exact origins; wildcards are not allowed");
            }
            URI uri;
            try {
                uri = URI.create(value);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                    "agentx.cors.allowed-origins contains an invalid origin", e);
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((!"http".equals(scheme) && !"https".equals(scheme))
                || uri.getHost() == null
                || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || (uri.getRawPath() != null && !uri.getRawPath().isEmpty()
                    && !"/".equals(uri.getRawPath()))) {
                throw new IllegalArgumentException(
                    "agentx.cors.allowed-origins entries must be exact http(s) origins without path or query");
            }
            normalized.add(scheme + "://" + uri.getRawAuthority().toLowerCase(Locale.ROOT));
        }
        return List.copyOf(normalized);
    }
}
