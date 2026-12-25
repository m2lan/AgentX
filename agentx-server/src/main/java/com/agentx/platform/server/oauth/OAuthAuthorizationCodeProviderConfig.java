package com.agentx.platform.server.oauth;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Administrator configuration for one per-user OAuth 2.0 authorization-code
 * provider (PKCE, server-side client). All endpoints and tool mappings are
 * explicit; no value can be selected by a model or request body.
 */
public final class OAuthAuthorizationCodeProviderConfig {

    private static final Pattern NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9._-]{0,63}$");
    private static final Pattern TOOL_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,63}$");

    private final String name;
    private final URI authorizationUri;
    private final URI tokenUri;
    private final URI revocationUri;
    private final String clientId;
    private final String clientSecret;
    private final URI redirectUri;
    private final List<String> scopes;
    private final Set<String> allowedTools;
    private final Duration expirySkew;
    private final Duration requestTimeout;

    public OAuthAuthorizationCodeProviderConfig(
        String name,
        String authorizationUri,
        String tokenUri,
        String revocationUri,
        String clientId,
        String clientSecret,
        String redirectUri,
        List<String> scopes,
        List<String> allowedTools,
        long expirySkewSeconds,
        long requestTimeoutMs
    ) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(
                "name must match [A-Za-z][A-Za-z0-9._-]{0,63}");
        }
        this.name = name;
        this.authorizationUri = requiredHttpUri("authorization-uri", authorizationUri);
        this.tokenUri = requiredHttpUri("token-uri", tokenUri);
        this.revocationUri = requiredHttpUri("revocation-uri", revocationUri);
        if (clientId == null || clientId.isBlank() || clientId.length() > 256) {
            throw new IllegalArgumentException("client-id must be 1-256 non-blank characters");
        }
        if (clientSecret == null || clientSecret.isBlank() || clientSecret.length() > 4_096) {
            throw new IllegalArgumentException("client-secret must be 1-4096 non-blank characters");
        }
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.redirectUri = redirectUri(redirectUri);
        this.scopes = scopeList(scopes);
        this.allowedTools = toolSet(allowedTools);
        if (expirySkewSeconds < 0 || expirySkewSeconds > 3_600) {
            throw new IllegalArgumentException("expiry-skew-seconds must be between 0 and 3600");
        }
        if (requestTimeoutMs < 100 || requestTimeoutMs > 60_000) {
            throw new IllegalArgumentException("request-timeout-ms must be between 100 and 60000");
        }
        this.expirySkew = Duration.ofSeconds(expirySkewSeconds);
        this.requestTimeout = Duration.ofMillis(requestTimeoutMs);
    }

    public String name() {
        return name;
    }

    public URI authorizationUri() {
        return authorizationUri;
    }

    public URI tokenUri() {
        return tokenUri;
    }

    public URI revocationUri() {
        return revocationUri;
    }

    public String clientId() {
        return clientId;
    }

    public String clientSecret() {
        return clientSecret;
    }

    public URI redirectUri() {
        return redirectUri;
    }

    public List<String> scopes() {
        return scopes;
    }

    public Set<String> allowedTools() {
        return allowedTools;
    }

    public Duration expirySkew() {
        return expirySkew;
    }

    public Duration requestTimeout() {
        return requestTimeout;
    }

    @Override
    public String toString() {
        return "OAuthAuthorizationCodeProviderConfig[name=" + name + "]";
    }

    private static URI requiredHttpUri(String field, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        URI uri;
        try {
            uri = URI.create(raw.trim());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(field + " must be a valid http(s) URI");
        }
        String scheme = uri.getScheme() == null
            ? ""
            : uri.getScheme().toLowerCase(Locale.ROOT);
        if ((!scheme.equals("http") && !scheme.equals("https"))
            || uri.getHost() == null
            || uri.getRawUserInfo() != null
            || uri.getRawQuery() != null
            || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(
                field + " must be an absolute http(s) URI without userinfo, query or fragment");
        }
        return uri;
    }

    private static URI redirectUri(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("redirect-uri is required");
        }
        URI uri;
        try {
            uri = URI.create(raw.trim());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("redirect-uri must be a valid http(s) URI");
        }
        String scheme = uri.getScheme() == null
            ? ""
            : uri.getScheme().toLowerCase(Locale.ROOT);
        if ((!scheme.equals("http") && !scheme.equals("https"))
            || uri.getHost() == null
            || uri.getRawUserInfo() != null
            || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(
                "redirect-uri must be an absolute http(s) URI without userinfo or fragment");
        }
        return uri;
    }

    private static List<String> scopeList(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> scopes = new LinkedHashSet<>();
        for (String scope : raw) {
            if (scope == null || scope.isBlank() || scope.length() > 256
                || scope.chars().anyMatch(Character::isWhitespace)
                || scope.chars().anyMatch(c -> c < 0x21 || c == 0x22 || c == 0x5c)) {
                throw new IllegalArgumentException(
                    "scopes must contain non-blank tokens without whitespace");
            }
            scopes.add(scope);
        }
        return List.copyOf(scopes);
    }

    private static Set<String> toolSet(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            throw new IllegalArgumentException("allowed-tools must contain at least one tool");
        }
        LinkedHashSet<String> tools = new LinkedHashSet<>();
        for (String tool : raw) {
            if (tool == null || !TOOL_NAME.matcher(tool).matches()) {
                throw new IllegalArgumentException(
                    "allowed-tools must contain valid platform tool names");
            }
            tools.add(tool);
        }
        return Set.copyOf(tools);
    }
}
