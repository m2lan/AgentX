package com.agentx.platform.server.console;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.console.ConsoleRoles;
import com.agentx.platform.core.console.ConsoleSessionKind;
import com.agentx.platform.core.console.InMemoryOidcAuthStateStore;
import com.agentx.platform.core.console.OidcAuthState;
import com.agentx.platform.core.console.OidcAuthStateStore;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.server.config.OidcConsoleProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Standard OIDC console administrator login (Authorization Code + PKCE S256).
 * Pending state/nonce/code_verifier values are kept server-side through the
 * shared, one-time {@link OidcAuthStateStore}; state and browser binding are
 * stored only as hashes. Verified ID Token claims are mapped to a
 * {@link ConsoleIdentity} of kind ADMIN only. Tokens never leave this class
 * in logs, storage or responses, and an OIDC admin session can never issue an
 * approver token.
 */
public final class OidcConsoleAuthProvider {

    private static final Logger log = LoggerFactory.getLogger(OidcConsoleAuthProvider.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Pattern USERNAME =
        Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._@+~-]{0,63}$");
    private static final Pattern SCOPE_ID =
        Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$");
    private static final String FAILED = "OIDC login failed";
    private static final String FORBIDDEN = "OIDC roles are not allowed";

    private final OidcConsoleProperties properties;
    private final RoleCatalog roleCatalog;
    private final Clock clock;
    private final OidcProviderClient client;
    private final OidcAuthStateStore stateStore;

    /**
     * Convenience constructor for pure unit tests; the Spring configuration
     * always injects the shared JDBC-backed store for production.
     */
    public OidcConsoleAuthProvider(
        OidcConsoleProperties properties,
        RoleCatalog roleCatalog,
        Clock clock
    ) {
        this(properties, roleCatalog, clock, new InMemoryOidcAuthStateStore());
    }

    public OidcConsoleAuthProvider(
        OidcConsoleProperties properties,
        RoleCatalog roleCatalog,
        Clock clock,
        OidcAuthStateStore stateStore
    ) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.roleCatalog = roleCatalog;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.stateStore = Objects.requireNonNull(stateStore, "stateStore");
        if (properties.isEnabled()) {
            validateConfiguration();
            this.client = new OidcProviderClient(properties, clock);
        } else {
            this.client = null;
        }
    }

    public boolean enabled() {
        return properties.isEnabled();
    }

    public String displayName() {
        return properties.getDisplayName();
    }

    /**
     * Creates a bounded, one-time authorization transaction and returns the
     * IdP authorization URL plus the raw one-time browser binding value that
     * the controller puts into an HttpOnly cookie. Redirects go to the
     * configured redirect URI.
     */
    public AuthorizationStart beginAuthorization() {
        requireEnabled();
        OidcProviderClient.Discovery discovery = client.discovery();
        String state = randomToken();
        String nonce = randomToken();
        String codeVerifier = randomToken();
        String browserBinding = randomToken();
        String codeChallenge = pkceChallenge(codeVerifier);
        Instant now = clock.instant();
        stateStore.save(
            new OidcAuthState(
                sha256Hex(state),
                nonce,
                codeVerifier,
                properties.getRedirectUri(),
                sha256Hex(browserBinding),
                now.plusSeconds(properties.getStateTtlSeconds())),
            now,
            properties.getMaxPendingStates());
        Map<String, String> query = new LinkedHashMap<>();
        query.put("response_type", "code");
        query.put("client_id", properties.getClientId());
        query.put("redirect_uri", properties.getRedirectUri());
        query.put("scope", properties.getScopes());
        query.put("state", state);
        query.put("nonce", nonce);
        query.put("code_challenge", codeChallenge);
        query.put("code_challenge_method", "S256");
        return new AuthorizationStart(
            appendQuery(discovery.authorizationEndpoint(), query), browserBinding);
    }

    /**
     * Completes the authorization transaction. The pending state is consumed
     * by its hash before any network call and before the browser binding is
     * validated, so a replayed, expired or cross-site callback is always
     * rejected and the state can never be reused.
     */
    public ConsoleIdentity completeAuthorization(
        String code,
        String state,
        String browserBinding
    ) {
        requireEnabled();
        Instant now = clock.instant();
        OidcAuthState authorization = state == null || state.isBlank()
            ? null
            : stateStore.consume(sha256Hex(state), now).orElse(null);
        if (authorization == null || !authorization.expiresAt().isAfter(now)) {
            throw PlatformException.unauthenticated(FAILED);
        }
        if (!bindingMatches(authorization.browserBindingSha256(), browserBinding)) {
            throw PlatformException.unauthenticated(FAILED);
        }
        if (code == null || code.isBlank()) {
            throw PlatformException.unauthenticated(FAILED);
        }
        OidcProviderClient.Discovery discovery = client.discovery();
        String idToken = client.exchangeCode(
            discovery, code, authorization.codeVerifier(), authorization.redirectUri());
        JsonNode claims = client.verifyIdToken(
            discovery, idToken, authorization.nonce());
        return mapIdentity(claims);
    }

    /**
     * Drops a pending transaction, e.g. when the IdP redirects with an error.
     * The row is removed only when the browser binding matches; all other
     * cases are silently ignored.
     */
    public void cancelAuthorization(String state, String browserBinding) {
        if (state == null || state.isBlank()
            || browserBinding == null || browserBinding.isBlank()) {
            return;
        }
        stateStore.cancel(sha256Hex(state), sha256Hex(browserBinding), clock.instant());
    }

    private static boolean bindingMatches(String expectedHash, String browserBinding) {
        if (expectedHash == null || browserBinding == null || browserBinding.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
            expectedHash.getBytes(StandardCharsets.US_ASCII),
            sha256Hex(browserBinding).getBytes(StandardCharsets.US_ASCII));
    }

    private ConsoleIdentity mapIdentity(JsonNode claims) {
        String username = text(claims, properties.getUsernameClaim());
        if (username == null || username.isBlank()) {
            username = text(claims, "sub");
        }
        if (username == null || !USERNAME.matcher(username).matches()) {
            log.warn("OIDC login rejected: mapped username is missing or invalid");
            throw PlatformException.unauthenticated(FAILED);
        }
        String tenant = requiredScope(claims, properties.getTenantClaim());
        String workspace = requiredScope(claims, properties.getWorkspaceClaim());
        Set<String> roles = resolveRoles(claims);
        return new ConsoleIdentity(
            ConsoleSessionKind.ADMIN,
            username,
            tenant,
            workspace,
            "",
            "",
            roles
        );
    }

    private String requiredScope(JsonNode claims, String claimName) {
        String value = text(claims, claimName);
        if (value == null || !SCOPE_ID.matcher(value).matches()) {
            log.warn("OIDC login rejected: tenant/workspace claim is missing or invalid");
            throw PlatformException.unauthenticated(FAILED);
        }
        return value;
    }

    private Set<String> resolveRoles(JsonNode claims) {
        JsonNode node = claims.get(properties.getRolesClaim());
        List<String> rawRoles = new ArrayList<>();
        if (node != null) {
            if (node.isString()) {
                rawRoles.add(node.asString());
            } else if (node.isArray()) {
                for (JsonNode entry : node) {
                    if (entry.isString()) {
                        rawRoles.add(entry.asString());
                    }
                }
            }
        }
        Set<String> roles = new TreeSet<>();
        if (!properties.getRoleMappings().isEmpty()) {
            for (String raw : rawRoles) {
                String mapped = properties.getRoleMappings().get(raw);
                if (mapped != null) {
                    roles.add(mapped);
                }
            }
        } else {
            for (String raw : rawRoles) {
                if (ConsoleRoles.CONFIGURABLE_ADMIN_ROLES.contains(raw)) {
                    roles.add(raw);
                }
            }
        }
        if (roles.isEmpty()) {
            throw forbidden();
        }
        for (String role : roles) {
            if (!ConsoleRoles.CONFIGURABLE_ADMIN_ROLES.contains(role)
                || (roleCatalog != null && roleCatalog.isRestricted()
                    && !roleCatalog.allows(role))) {
                throw forbidden();
            }
        }
        return roles;
    }

    private static PlatformException forbidden() {
        return new PlatformException(PlatformException.Code.FORBIDDEN, FORBIDDEN);
    }

    private void requireEnabled() {
        if (!properties.isEnabled() || client == null) {
            throw PlatformException.notFound("Console SSO is disabled");
        }
    }

    private void validateConfiguration() {
        String issuer = required("issuer-uri", properties.getIssuerUri());
        requireHttpUri("issuer-uri", issuer);
        required("client-id", properties.getClientId());
        String redirect = required("redirect-uri", properties.getRedirectUri());
        requireHttpUri("redirect-uri", redirect);
        if (properties.getScopes() == null
            || !List.of(properties.getScopes().trim().split("\\s+")).contains("openid")) {
            throw new IllegalArgumentException(
                "agentx.console.oidc.scopes must include 'openid'");
        }
        if (properties.getClientSecret() != null
            && properties.getClientSecret().length() > 4096) {
            throw new IllegalArgumentException(
                "agentx.console.oidc.client-secret must be at most 4096 characters");
        }
        required("username-claim", properties.getUsernameClaim());
        required("tenant-claim", properties.getTenantClaim());
        required("workspace-claim", properties.getWorkspaceClaim());
        required("roles-claim", properties.getRolesClaim());
        if (properties.getDisplayName() == null || properties.getDisplayName().isBlank()) {
            throw new IllegalArgumentException(
                "agentx.console.oidc.display-name must not be blank");
        }
        if (properties.getConnectTimeoutMs() < 100
            || properties.getConnectTimeoutMs() > 60_000
            || properties.getRequestTimeoutMs() < 100
            || properties.getRequestTimeoutMs() > 60_000) {
            throw new IllegalArgumentException(
                "agentx.console.oidc timeouts must be between 100 and 60000 ms");
        }
        if (properties.getMaxResponseBytes() < 1024
            || properties.getMaxResponseBytes() > 1_048_576) {
            throw new IllegalArgumentException(
                "agentx.console.oidc.max-response-bytes must be between 1024 and 1048576");
        }
        if (properties.getStateTtlSeconds() < 30
            || properties.getStateTtlSeconds() > 3600
            || properties.getMaxPendingStates() < 1
            || properties.getMaxPendingStates() > 10_000) {
            throw new IllegalArgumentException(
                "agentx.console.oidc state TTL or max pending states is out of range");
        }
        if (properties.getJwksCacheTtlSeconds() < 1
            || properties.getJwksMinRefreshSeconds() < 1
            || properties.getClockSkewSeconds() < 0
            || properties.getClockSkewSeconds() > 300) {
            throw new IllegalArgumentException(
                "agentx.console.oidc JWKS/clock settings are out of range");
        }
        for (Map.Entry<String, String> mapping : properties.getRoleMappings().entrySet()) {
            if (mapping.getKey() == null || mapping.getKey().isBlank()
                || mapping.getValue() == null
                || !ConsoleRoles.CONFIGURABLE_ADMIN_ROLES.contains(mapping.getValue())
                || (roleCatalog != null && roleCatalog.isRestricted()
                    && !roleCatalog.allows(mapping.getValue()))) {
                throw new IllegalArgumentException(
                    "agentx.console.oidc.role-mappings must map claim values to "
                        + "allowed console roles");
            }
        }
    }

    private static String required(String name, String value) {
        if (value == null || value.isBlank() || value.length() > 2048) {
            throw new IllegalArgumentException(
                "agentx.console.oidc." + name + " is required when OIDC is enabled");
        }
        return value.trim();
    }

    private static void requireHttpUri(String name, String value) {
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme() == null
                ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if ((!scheme.equals("http") && !scheme.equals("https"))
                || uri.getHost() == null
                || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null) {
                throw new IllegalArgumentException(
                    "agentx.console.oidc." + name
                        + " must be an absolute http(s) URI without userinfo or fragment");
            }
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException(
                "agentx.console.oidc." + name
                    + " must be an absolute http(s) URI without userinfo or fragment");
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isString()) {
            return null;
        }
        String text = value.asString();
        return text.isEmpty() ? null : text;
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    private static String pkceChallenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return ENCODER.encodeToString(digest);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    private static URI appendQuery(URI endpoint, Map<String, String> query) {
        StringBuilder builder = new StringBuilder(endpoint.toString());
        builder.append(endpoint.getRawQuery() == null ? '?' : '&');
        boolean first = true;
        for (Map.Entry<String, String> entry : query.entrySet()) {
            if (!first) {
                builder.append('&');
            }
            first = false;
            builder.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8));
            builder.append('=');
            builder.append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8)
                .replace("+", "%20"));
        }
        return URI.create(builder.toString());
    }

    public record AuthorizationStart(URI authorizationUri, String browserBinding) {
    }
}
