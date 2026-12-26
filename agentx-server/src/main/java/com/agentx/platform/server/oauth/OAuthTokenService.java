package com.agentx.platform.server.oauth;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ToolInvocationContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * OAuth 2.0 client-credentials access tokens for allowlisted connector tools.
 *
 * <p>This is a connector-level shared identity, not per-user authorization.
 * Tokens are cached only in memory (never persisted or logged), refreshed
 * before expiry, and can be revoked through their configured revocation
 * endpoint. An unknown tool or a failed token request returns empty so the
 * connector fails closed without contacting the upstream tool endpoint.</p>
 */
public final class OAuthTokenService implements DelegatedCredentialProvider {

    private static final Logger log = LoggerFactory.getLogger(OAuthTokenService.class);
    private static final int MAX_TOKEN_RESPONSE_BYTES = 64 * 1024;

    private final Map<String, ClientState> clientsByName;
    private final Map<String, ClientState> clientsByTool;
    private final Clock clock;
    private final HttpClient http;
    private final JsonMapper json;

    public OAuthTokenService(List<OAuthClientConfig> clients, Clock clock) {
        Objects.requireNonNull(clients, "clients");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (clients.isEmpty()) {
            throw new IllegalArgumentException("At least one OAuth client is required");
        }
        Map<String, ClientState> byName = new LinkedHashMap<>();
        Map<String, ClientState> byTool = new LinkedHashMap<>();
        for (OAuthClientConfig config : clients) {
            Objects.requireNonNull(config, "client");
            ClientState state = new ClientState(config);
            if (byName.putIfAbsent(config.name(), state) != null) {
                throw new IllegalArgumentException("Duplicate OAuth client name: " + config.name());
            }
            for (String tool : config.allowedTools()) {
                if (byTool.putIfAbsent(tool, state) != null) {
                    throw new IllegalArgumentException(
                        "OAuth tool is assigned to more than one client: " + tool);
                }
            }
        }
        this.clientsByName = Map.copyOf(byName);
        this.clientsByTool = Map.copyOf(byTool);
        this.http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
        this.json = JsonMapper.builder().build();
    }

    @Override
    public Optional<DelegatedCredential> credentialFor(
        ToolInvocationContext context,
        String toolName
    ) {
        if (context == null || toolName == null) {
            return Optional.empty();
        }
        ClientState state = clientsByTool.get(toolName);
        if (state == null) {
            return Optional.empty();
        }
        return credential(state);
    }

    /**
     * Revokes the currently cached access token at the client's configured
     * revocation endpoint and clears the in-memory cache. Calling it when no
     * token is cached is an idempotent no-op.
     */
    public void revoke(String clientName) {
        ClientState state = clientsByName.get(clientName);
        if (state == null) {
            throw PlatformException.notFound("OAuth client not found");
        }
        OAuthClientConfig config = state.config;
        if (config.revocationUri() == null) {
            throw PlatformException.invalid("OAuth client has no revocation endpoint");
        }
        synchronized (state) {
            CachedToken cached = state.token;
            if (cached == null) {
                return;
            }
            String form = "token=" + formEncode(cached.accessToken())
                + "&token_type_hint=access_token";
            HttpRequest request = HttpRequest.newBuilder(config.revocationUri())
                .timeout(config.requestTimeout())
                .header("Authorization", basicAuthorization(config))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
            try {
                HttpResponse<Void> response = send(request, HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw PlatformException.internal("OAuth token revocation failed", null);
                }
            } catch (PlatformException failure) {
                throw failure;
            } catch (RuntimeException failure) {
                log.warn("OAuth client {} token revocation failed ({})",
                    config.name(), failure.getClass().getSimpleName());
                throw PlatformException.internal("OAuth token revocation failed", failure);
            }
            state.token = null;
        }
    }

    /**
     * Returns only token lifecycle metadata for each shared client; token
     * values and credentials are never included.
     */
    public List<OAuthTokenCacheStatus> runtimeStatus() {
        return clientsByName.values().stream()
            .map(state -> {
                synchronized (state) {
                    CachedToken token = state.token;
                    if (token == null) {
                        return new OAuthTokenCacheStatus(
                            state.config.name(), false, null, null);
                    }
                    return new OAuthTokenCacheStatus(
                        state.config.name(), true,
                        token.expiresAt(), token.refreshAt());
                }
            })
            .sorted(Comparator.comparing(OAuthTokenCacheStatus::clientName))
            .toList();
    }

    private Optional<DelegatedCredential> credential(ClientState state) {
        synchronized (state) {
            Instant now = clock.instant();
            CachedToken cached = state.token;
            if (cached != null && now.isBefore(cached.refreshAt())) {
                return Optional.of(cached.credential());
            }
            try {
                CachedToken fresh = fetchToken(state.config, now);
                state.token = fresh;
                return Optional.of(fresh.credential());
            } catch (RuntimeException failure) {
                if (cached != null && now.isBefore(cached.expiresAt())) {
                    log.warn("OAuth client {} token refresh failed ({}); using the cached token "
                            + "until its expiry",
                        state.config.name(), failure.getClass().getSimpleName());
                    return Optional.of(cached.credential());
                }
                state.token = null;
                log.warn("OAuth client {} token request failed ({})",
                    state.config.name(), failure.getClass().getSimpleName());
                return Optional.empty();
            }
        }
    }

    private CachedToken fetchToken(OAuthClientConfig config, Instant now) {
        String scope = String.join(" ", config.scopes());
        String form = "grant_type=client_credentials"
            + (scope.isEmpty() ? "" : "&scope=" + formEncode(scope));
        HttpRequest request = HttpRequest.newBuilder(config.tokenUri())
            .timeout(config.requestTimeout())
            .header("Authorization", basicAuthorization(config))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build();
        String body = tokenResponseBody(request, config.requestTimeout());
        JsonNode parsed;
        try {
            parsed = json.readTree(body);
        } catch (RuntimeException invalidJson) {
            throw new IllegalStateException("OAuth token response is not JSON");
        }
        if (parsed == null || !parsed.isObject()) {
            throw new IllegalStateException("OAuth token response is not a JSON object");
        }
        String accessToken = requiredText(parsed, "access_token");
        String tokenType = requiredText(parsed, "token_type");
        if (!"Bearer".equalsIgnoreCase(tokenType.trim())) {
            throw new IllegalStateException("OAuth token_type must be Bearer");
        }
        if (accessToken.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalStateException("OAuth access token contains whitespace");
        }
        long expiresIn = seconds(parsed.get("expires_in"));
        Instant expiresAt = now.plusSeconds(expiresIn);
        Instant refreshAt = expiresAt.minus(config.expirySkew());
        DelegatedCredential credential =
            new DelegatedCredential("Bearer " + accessToken);
        return new CachedToken(accessToken, credential, expiresAt, refreshAt);
    }

    private static String requiredText(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isString() || value.asString().isBlank()) {
            throw new IllegalStateException("OAuth token response is missing " + field);
        }
        return value.asString();
    }

    private static long seconds(JsonNode value) {
        long seconds;
        if (value != null && value.isNumber()) {
            seconds = value.longValue();
        } else if (value != null && value.isString()) {
            try {
                seconds = Long.parseLong(value.asString());
            } catch (NumberFormatException invalid) {
                throw new IllegalStateException("OAuth expires_in is invalid");
            }
        } else {
            throw new IllegalStateException("OAuth token response is missing expires_in");
        }
        if (seconds <= 0) {
            throw new IllegalStateException("OAuth expires_in must be positive");
        }
        return seconds;
    }

    private <T> HttpResponse<T> send(
        HttpRequest request,
        HttpResponse.BodyHandler<T> handler
    ) {
        try {
            return http.send(request, handler);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OAuth request interrupted");
        } catch (IOException failure) {
            throw new IllegalStateException("OAuth request failed");
        }
    }

    /**
     * Reads a token response with the configured deadline while refusing to
     * buffer more than the fixed limit. The body is never logged even when it
     * is malformed, oversized or an error response.
     */
    private String tokenResponseBody(HttpRequest request, Duration timeout) {
        CompletableFuture<HttpResponse<InputStream>> future =
            http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        try {
            HttpResponse<InputStream> response = future.get(
                timeout.toMillis(), TimeUnit.MILLISECONDS);
            try (InputStream stream = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    throw new IllegalStateException(
                        "OAuth token endpoint returned an error status");
                }
                byte[] bytes = stream.readNBytes(MAX_TOKEN_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_TOKEN_RESPONSE_BYTES) {
                    throw new IllegalStateException("OAuth token response is too large");
                }
                return new String(bytes, StandardCharsets.UTF_8);
            }
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("OAuth request interrupted");
        } catch (TimeoutException timedOut) {
            future.cancel(true);
            throw new IllegalStateException("OAuth token request timed out");
        } catch (ExecutionException failed) {
            throw new IllegalStateException("OAuth request failed");
        } catch (IOException unreadable) {
            future.cancel(true);
            throw new IllegalStateException("OAuth token response could not be read");
        }
    }

    private static String basicAuthorization(OAuthClientConfig config) {
        String credentials = formEncode(config.clientId()) + ":" + formEncode(config.clientSecret());
        return "Basic " + Base64.getEncoder().encodeToString(
            credentials.getBytes(StandardCharsets.UTF_8));
    }

    private static String formEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static final class ClientState {

        private final OAuthClientConfig config;
        private CachedToken token;

        private ClientState(OAuthClientConfig config) {
            this.config = Objects.requireNonNull(config, "config");
        }
    }

    private record CachedToken(
        String accessToken,
        DelegatedCredential credential,
        Instant expiresAt,
        Instant refreshAt
    ) {

        @Override
        public String toString() {
            return "CachedToken[REDACTED]";
        }
    }
}
