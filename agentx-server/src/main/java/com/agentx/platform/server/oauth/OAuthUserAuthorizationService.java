package com.agentx.platform.server.oauth;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.oauth.OAuthAuthorizationState;
import com.agentx.platform.core.oauth.OAuthUserConnection;
import com.agentx.platform.core.oauth.OAuthUserConnectionStore;
import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.protocol.OAuthAuthorizationStartView;
import com.agentx.platform.protocol.OAuthUserConnectionView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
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
 * Host-mediated OAuth 2.0 authorization-code flow with PKCE per user.
 *
 * <p>The host's redirect handler sends the authorization code and state back
 * with the same embed bearer token. State and PKCE verifier live in the
 * database for a short TTL; access/refresh tokens are stored only as
 * authenticated ciphertext. Only the server-resolved principal owns a
 * connection. This service also acts as a DelegatedCredentialProvider for the
 * explicitly mapped tools, refreshing an expiring access token once before an
 * invocation.</p>
 */
public final class OAuthUserAuthorizationService
    implements DelegatedCredentialProvider, Ordered {

    private static final Logger log =
        LoggerFactory.getLogger(OAuthUserAuthorizationService.class);
    private static final Duration STATE_TTL = Duration.ofMinutes(10);
    private static final int MAX_TOKEN_RESPONSE_BYTES = 64 * 1024;
    private static final int LOCK_STRIPES = 64;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Map<String, OAuthAuthorizationCodeProviderConfig> providersByName;
    private final Map<String, OAuthAuthorizationCodeProviderConfig> providersByTool;
    private final OAuthUserConnectionStore store;
    private final OAuthTokenCipher cipher;
    private final Clock clock;
    private final HttpClient http;
    private final JsonMapper json;
    private final Object[] locks = new Object[LOCK_STRIPES];

    public OAuthUserAuthorizationService(
        List<OAuthAuthorizationCodeProviderConfig> providers,
        OAuthUserConnectionStore store,
        OAuthTokenCipher cipher,
        Clock clock
    ) {
        Objects.requireNonNull(providers, "providers");
        this.store = Objects.requireNonNull(store, "store");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (providers.isEmpty()) {
            throw new IllegalArgumentException("At least one OAuth authorization-code provider is required");
        }
        Map<String, OAuthAuthorizationCodeProviderConfig> byName = new LinkedHashMap<>();
        Map<String, OAuthAuthorizationCodeProviderConfig> byTool = new LinkedHashMap<>();
        for (OAuthAuthorizationCodeProviderConfig provider : providers) {
            Objects.requireNonNull(provider, "provider");
            if (byName.putIfAbsent(provider.name(), provider) != null) {
                throw new IllegalArgumentException("Duplicate OAuth provider name: " + provider.name());
            }
            for (String tool : provider.allowedTools()) {
                if (byTool.putIfAbsent(tool, provider) != null) {
                    throw new IllegalArgumentException(
                        "OAuth tool is assigned to more than one provider: " + tool);
                }
            }
        }
        this.providersByName = Map.copyOf(byName);
        this.providersByTool = Map.copyOf(byTool);
        this.http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
        this.json = JsonMapper.builder().build();
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
    }

    @Override
    public int getOrder() {
        // Per-user connections are more specific than shared client credentials.
        return -100;
    }

    public OAuthAuthorizationStartView startAuthorization(Principal actor, String providerName) {
        Objects.requireNonNull(actor, "actor");
        OAuthAuthorizationCodeProviderConfig provider = provider(providerName);
        Instant now = clock.instant();
        store.deleteExpiredStates(now);
        String state = randomToken(32);
        String codeVerifier = randomToken(64);
        String challenge = pkceChallenge(codeVerifier);
        Instant expiresAt = now.plus(STATE_TTL);
        store.insertState(new OAuthAuthorizationState(
            state,
            provider.name(),
            actor.tenantId(),
            actor.workspaceId(),
            actor.agentId(),
            actor.externalUserId(),
            provider.redirectUri().toString(),
            codeVerifier,
            expiresAt,
            now
        ));
        return new OAuthAuthorizationStartView(
            provider.name(),
            authorizationUrl(provider, state, challenge),
            state,
            expiresAt
        );
    }

    public OAuthUserConnectionView completeAuthorization(
        Principal actor,
        String providerName,
        String stateValue,
        String code
    ) {
        Objects.requireNonNull(actor, "actor");
        OAuthAuthorizationCodeProviderConfig provider = provider(providerName);
        if (stateValue == null || stateValue.isBlank() || code == null || code.isBlank()) {
            throw PlatformException.invalid("state and code are required");
        }
        Instant now = clock.instant();
        OAuthAuthorizationState state = store.findState(stateValue)
            .orElseThrow(() -> PlatformException.invalid(
                "OAuth authorization state is invalid or expired"));
        if (!state.provider().equals(provider.name())
            || !state.tenantId().equals(actor.tenantId())
            || !state.workspaceId().equals(actor.workspaceId())
            || !state.agentId().equals(actor.agentId())
            || !state.externalUserId().equals(actor.externalUserId())
            || !state.redirectUri().equals(provider.redirectUri().toString())) {
            throw PlatformException.invalid("OAuth authorization state is invalid or expired");
        }
        if (!now.isBefore(state.expiresAt())) {
            store.deleteState(stateValue);
            throw PlatformException.invalid("OAuth authorization state is invalid or expired");
        }
        if (!store.deleteState(stateValue)) {
            throw PlatformException.invalid("OAuth authorization state is invalid or expired");
        }
        try {
            TokenResponse token = exchangeCode(provider, state, code);
            if (token.refreshToken() == null) {
                throw new IllegalStateException("refresh_token is missing");
            }
            Instant expiresAt = now.plusSeconds(token.expiresIn());
            OAuthUserConnection connection = new OAuthUserConnection(
                provider.name(),
                actor.tenantId(),
                actor.workspaceId(),
                actor.agentId(),
                actor.externalUserId(),
                cipher.encrypt(token.accessToken()),
                cipher.encrypt(token.refreshToken()),
                expiresAt,
                String.join(" ", provider.scopes()),
                now,
                now
            );
            store.saveConnection(connection);
            return new OAuthUserConnectionView(provider.name(), true, expiresAt, now);
        } catch (RuntimeException failure) {
            log.warn("OAuth authorization-code exchange failed for provider {} ({})",
                provider.name(), failure.getClass().getSimpleName());
            throw PlatformException.invalid("OAuth authorization could not be completed");
        }
    }

    public List<OAuthUserConnectionView> listConnections(Principal actor) {
        Objects.requireNonNull(actor, "actor");
        List<OAuthUserConnectionView> views = new ArrayList<>();
        for (OAuthUserConnection connection : store.listConnections(
            actor.tenantId(), actor.workspaceId(), actor.agentId(), actor.externalUserId())) {
            views.add(new OAuthUserConnectionView(
                connection.provider(),
                true,
                connection.accessExpiresAt(),
                connection.updatedAt()
            ));
        }
        return List.copyOf(views);
    }

    public OAuthUserConnectionView revoke(Principal actor, String providerName) {
        Objects.requireNonNull(actor, "actor");
        OAuthAuthorizationCodeProviderConfig provider = provider(providerName);
        Optional<OAuthUserConnection> found = store.findConnection(
            provider.name(), actor.tenantId(), actor.workspaceId(),
            actor.agentId(), actor.externalUserId());
        if (found.isEmpty()) {
            return new OAuthUserConnectionView(provider.name(), false, null, null);
        }
        OAuthUserConnection connection = found.get();
        try {
            String refreshToken = cipher.decrypt(connection.refreshTokenCiphertext());
            String form = "token=" + formEncode(refreshToken)
                + "&token_type_hint=refresh_token";
            HttpRequest request = HttpRequest.newBuilder(provider.revocationUri())
                .timeout(provider.requestTimeout())
                .header("Authorization", basicAuthorization(provider))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
            HttpResponse<Void> response =
                http.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("revocation endpoint returned an error status");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            log.warn("OAuth user revocation was interrupted for provider {}", provider.name());
            throw PlatformException.internal("OAuth token revocation failed", null);
        } catch (RuntimeException | IOException failure) {
            log.warn("OAuth user revocation failed for provider {} ({})",
                provider.name(), failure.getClass().getSimpleName());
            throw PlatformException.internal("OAuth token revocation failed", null);
        }
        store.deleteConnection(
            provider.name(), actor.tenantId(), actor.workspaceId(),
            actor.agentId(), actor.externalUserId());
        return new OAuthUserConnectionView(provider.name(), false, null, null);
    }

    @Override
    public Optional<DelegatedCredential> credentialFor(
        ToolInvocationContext context,
        String toolName
    ) {
        if (context == null || toolName == null) {
            return Optional.empty();
        }
        OAuthAuthorizationCodeProviderConfig provider = providersByTool.get(toolName);
        if (provider == null) {
            return Optional.empty();
        }
        String lockKey = provider.name() + "\n" + context.tenantId() + "\n"
            + context.workspaceId() + "\n" + context.agentId() + "\n"
            + context.externalUserId();
        Object lock = locks[Math.floorMod(lockKey.hashCode(), locks.length)];
        synchronized (lock) {
            Optional<OAuthUserConnection> found = store.findConnection(
                provider.name(), context.tenantId(), context.workspaceId(),
                context.agentId(), context.externalUserId());
            if (found.isEmpty()) {
                return Optional.empty();
            }
            try {
                Instant now = clock.instant();
                OAuthUserConnection connection = found.get();
                if (now.isBefore(connection.accessExpiresAt().minus(provider.expirySkew()))) {
                    return credential(connection);
                }
                return credential(refreshConnection(connection, provider, now));
            } catch (RuntimeException failure) {
                log.warn("OAuth user credential refresh failed for provider {} ({})",
                    provider.name(), failure.getClass().getSimpleName());
                return Optional.empty();
            }
        }
    }

    private Optional<DelegatedCredential> credential(OAuthUserConnection connection) {
        String accessToken = cipher.decrypt(connection.accessTokenCiphertext());
        return Optional.of(new DelegatedCredential("Bearer " + accessToken));
    }

    private OAuthUserConnection refreshConnection(
        OAuthUserConnection connection,
        OAuthAuthorizationCodeProviderConfig provider,
        Instant now
    ) {
        String refreshToken = cipher.decrypt(connection.refreshTokenCiphertext());
        String form = "grant_type=refresh_token&refresh_token=" + formEncode(refreshToken);
        TokenResponse token = tokenRequest(provider, form);
        String refreshCiphertext = token.refreshToken() == null
            ? connection.refreshTokenCiphertext()
            : cipher.encrypt(token.refreshToken());
        OAuthUserConnection updated = new OAuthUserConnection(
            connection.provider(),
            connection.tenantId(),
            connection.workspaceId(),
            connection.agentId(),
            connection.externalUserId(),
            cipher.encrypt(token.accessToken()),
            refreshCiphertext,
            now.plusSeconds(token.expiresIn()),
            connection.scopes(),
            connection.connectedAt(),
            now
        );
        store.saveConnection(updated);
        return updated;
    }

    private TokenResponse exchangeCode(
        OAuthAuthorizationCodeProviderConfig provider,
        OAuthAuthorizationState state,
        String code
    ) {
        String form = "grant_type=authorization_code"
            + "&code=" + formEncode(code)
            + "&redirect_uri=" + formEncode(state.redirectUri())
            + "&code_verifier=" + formEncode(state.codeVerifier());
        return tokenRequest(provider, form);
    }

    private TokenResponse tokenRequest(
        OAuthAuthorizationCodeProviderConfig provider,
        String form
    ) {
        HttpRequest request = HttpRequest.newBuilder(provider.tokenUri())
            .timeout(provider.requestTimeout())
            .header("Authorization", basicAuthorization(provider))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build();
        String body = tokenResponseBody(request, provider.requestTimeout());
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
        String refreshToken = optionalText(parsed, "refresh_token");
        return new TokenResponse(accessToken, refreshToken, seconds(parsed.get("expires_in")));
    }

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

    private OAuthAuthorizationCodeProviderConfig provider(String providerName) {
        OAuthAuthorizationCodeProviderConfig provider =
            providerName == null ? null : providersByName.get(providerName);
        if (provider == null) {
            throw PlatformException.notFound("OAuth provider not found");
        }
        return provider;
    }

    private static String authorizationUrl(
        OAuthAuthorizationCodeProviderConfig provider,
        String state,
        String challenge
    ) {
        StringBuilder url = new StringBuilder(provider.authorizationUri().toString())
            .append("?response_type=code")
            .append("&client_id=").append(formEncode(provider.clientId()))
            .append("&redirect_uri=").append(formEncode(provider.redirectUri().toString()));
        if (!provider.scopes().isEmpty()) {
            url.append("&scope=").append(formEncode(String.join(" ", provider.scopes())));
        }
        return url.append("&state=").append(formEncode(state))
            .append("&code_challenge=").append(formEncode(challenge))
            .append("&code_challenge_method=S256")
            .toString();
    }

    private static String randomToken(int bytes) {
        byte[] value = new byte[bytes];
        RANDOM.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static String pkceChallenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static String basicAuthorization(OAuthAuthorizationCodeProviderConfig provider) {
        String credentials = formEncode(provider.clientId()) + ":"
            + formEncode(provider.clientSecret());
        return "Basic " + Base64.getEncoder().encodeToString(
            credentials.getBytes(StandardCharsets.UTF_8));
    }

    private static String formEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String requiredText(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.isString() || value.asString().isBlank()) {
            throw new IllegalStateException("OAuth token response is missing " + field);
        }
        return value.asString();
    }

    private static String optionalText(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString() || value.asString().isBlank()) {
            throw new IllegalStateException("OAuth token response has an invalid " + field);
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

    private record TokenResponse(String accessToken, String refreshToken, long expiresIn) {
    }
}
