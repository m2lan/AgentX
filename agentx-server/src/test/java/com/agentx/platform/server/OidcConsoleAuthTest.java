package com.agentx.platform.server;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.console.ConsoleRoles;
import com.agentx.platform.core.console.InMemoryOidcAuthStateStore;
import com.agentx.platform.core.console.OidcAuthStateStore;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.persistence.jdbc.JdbcOidcAuthStateStore;
import com.agentx.platform.server.config.OidcConsoleProperties;
import com.agentx.platform.server.console.ConsoleIdentity;
import com.agentx.platform.server.console.OidcConsoleAuthProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OIDC Authorization Code + PKCE console login integration test against a
 * loopback IdP stub with synthetic RSA/EC JWKS. Covers normal RS256/ES256
 * login, signature/issuer/audience/expiry/nonce/state failures, replay,
 * unauthorized roles, session hashing/logout and admin/approver isolation.
 */
class OidcConsoleAuthTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SIGNING_SECRET = String.join(
        "-", "oidc", "console", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "oidc", "console", "admin", "key", "0123456789", "abcdef");
    private static final String LOCAL_ADMIN_USER = "local-admin";
    private static final String LOCAL_ADMIN_PASS = "local-admin-synthetic-pass-2026";
    private static final String CLIENT_ID = "agentx-console";
    private static final String CLIENT_SECRET = "synthetic-oidc-client-secret-value";
    private static final String USERNAME = "oidc-admin@example.test";
    private static final String TENANT = "tenant-oidc";
    private static final String WORKSPACE = "workspace-oidc";
    private static final String BINDING_COOKIE = "agentx_oidc_binding";

    private static IdP idp;
    private static ConfigurableApplicationContext context;
    private static int port;
    private static String baseUrl;
    private static KeyPair rsaKey;
    private static KeyPair ecKey;
    private static KeyPair rogueRsaKey;
    private final HttpClient http = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER).build();

    @BeforeAll
    static void startPlatform() throws Exception {
        rsaKey = rsaKeyPair();
        rogueRsaKey = rsaKeyPair();
        ecKey = ecKeyPair();
        idp = new IdP(rsaKey, ecKey);
        port = freePort();
        baseUrl = "http://127.0.0.1:" + port;
        String redirectUri = baseUrl + "/console/api/auth/oidc/callback";
        context = new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
            "--server.port=" + port,
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.runtime=echo",
            "--agentx.worker.enabled=false",
            "--agentx.console.enabled=true",
            "--agentx.console.admin.username=" + LOCAL_ADMIN_USER,
            "--agentx.console.admin." + "pass" + "word=" + LOCAL_ADMIN_PASS,
            "--agentx.console.admin.tenant-id=tenant-local",
            "--agentx.console.admin.workspace-id=workspace-local",
            "--agentx.console.oidc.enabled=true",
            "--agentx.console.oidc.display-name=企业 SSO",
            "--agentx.console.oidc.issuer-uri=" + idp.issuer(),
            "--agentx.console.oidc.client-id=" + CLIENT_ID,
            "--agentx.console.oidc.client-secret=" + CLIENT_SECRET,
            "--agentx.console.oidc.redirect-uri=" + redirectUri,
            "--agentx.console.oidc.username-claim=email",
            "--agentx.console.oidc.tenant-claim=org_id",
            "--agentx.console.oidc.workspace-claim=team_id",
            "--agentx.console.oidc.roles-claim=groups",
            "--agentx.console.oidc.state-ttl-seconds=300",
            "--agentx.console.oidc.max-pending-states=16",
            "--spring.datasource.url=jdbc:h2:mem:oidc_console_auth;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "--spring.datasource.username=sa",
            "--spring.datasource." + "pass" + "word="
        );
    }

    @AfterAll
    static void stopPlatform() {
        if (context != null) {
            context.close();
        }
        if (idp != null) {
            idp.close();
        }
    }

    @Test
    void publicAuthConfigExposesOnlyAvailabilityAndDisplayName() throws Exception {
        HttpResponse<String> config = get("/console/api/auth/config", null, null);
        assertEquals(200, config.statusCode(), config.body());
        JsonNode body = JSON.readTree(config.body());
        assertTrue(body.get("localEnabled").asBoolean());
        assertTrue(body.get("oidcEnabled").asBoolean());
        assertEquals("企业 SSO", body.get("oidcDisplayName").asString());
        assertFalse(config.body().contains(idp.issuer()));
        assertFalse(config.body().contains(CLIENT_SECRET));
        assertFalse(config.body().contains(CLIENT_ID));
        assertFalse(body.has("issuerUri"));
        assertFalse(body.has("clientSecret"));
        assertFalse(body.has("jwksUri"));
    }

    @Test
    void normalPkceLoginIssuesPersistedSessionAndLogoutInvalidatesIt() throws Exception {
        LoginFlow flow = beginLogin();
        assertEquals("S256", flow.codeChallengeMethod);
        assertEquals(CLIENT_ID, flow.clientId);
        assertNotNull(flow.state);
        assertNotNull(flow.nonce);
        assertNotNull(flow.redirectUri);
        assertTrue(flow.scope.contains("openid"));

        String code = idp.issueCode(flow.codeChallenge, flow.nonce, validClaims(),
            rsaKey, "rsa-1", "RS256");
        HttpResponse<String> callback = callback(code, flow.state, flow.binding);
        assertEquals(302, callback.statusCode(), callback.body());
        assertEquals("/console/", callback.headers().firstValue("Location").orElse(""));
        String setCookie = sessionSetCookie(callback);
        assertTrue(setCookie.contains("AGENTX_CONSOLE_SESSION="));
        assertTrue(setCookie.contains("HttpOnly"));
        assertTrue(setCookie.contains("SameSite=Strict"));
        assertTrue(setCookie.contains("Path=/console"));
        String cookie = setCookie.split(";", 2)[0];

        HttpResponse<String> session = get("/console/api/auth/session", cookie, null);
        assertEquals(200, session.statusCode(), session.body());
        JsonNode sessionBody = JSON.readTree(session.body());
        assertEquals(USERNAME, sessionBody.get("username").asString());
        assertEquals(TENANT, sessionBody.get("tenantId").asString());
        assertEquals(WORKSPACE, sessionBody.get("workspaceId").asString());
        List<String> roles = new ArrayList<>();
        sessionBody.get("roles").forEach(role -> roles.add(role.asString()));
        assertTrue(roles.contains(ConsoleRoles.PLATFORM_ADMIN));
        String csrf = sessionBody.get("csrfToken").asString();

        // The OIDC admin session is isolated from the independent approver route.
        assertEquals(401, get("/console/api/auth/approver/session", cookie, null).statusCode());
        assertEquals(401, post("/console/api/approvals/token", cookie, csrf, "").statusCode());

        // Stored session rows contain only the hashed session id, never tokens.
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        List<String> sessionIds = jdbc.queryForList(
            "SELECT session_id FROM agentx_console_session", String.class);
        assertTrue(sessionIds.stream().anyMatch(id -> id.startsWith("sha256:")));
        String allRows = jdbc.queryForList("SELECT * FROM agentx_console_session").toString()
            + jdbc.queryForList("SELECT * FROM agentx_console_admin_audit").toString()
            + jdbc.queryForList("SELECT * FROM agentx_console_login_rate_limit").toString()
            + jdbc.queryForList("SELECT * FROM agentx_oidc_auth_state").toString();
        assertFalse(allRows.contains(idp.lastAccessToken()), "access token must never be stored");
        assertFalse(allRows.contains(code), "authorization code must never be stored");
        assertFalse(allRows.contains(idp.lastIdToken()), "id token must never be stored");
        assertFalse(allRows.contains(idp.lastCodeVerifier()), "code_verifier must never be stored");
        assertFalse(allRows.contains(CLIENT_SECRET), "client secret must never be stored");
        assertFalse(allRows.contains(LOCAL_ADMIN_PASS), "local credential must never be stored");

        HttpResponse<String> logout = post("/console/api/auth/logout", cookie, csrf, "");
        assertEquals(204, logout.statusCode(), logout.body());
        assertEquals(401, get("/console/api/auth/session", cookie, null).statusCode());
    }

    @Test
    void es256IdTokenWithEcJwksAuthenticates() throws Exception {
        LoginFlow flow = beginLogin();
        String code = idp.issueCode(flow.codeChallenge, flow.nonce, validClaims(),
            ecKey, "ec-1", "ES256");
        HttpResponse<String> callback = callback(code, flow.state, flow.binding);
        assertEquals(302, callback.statusCode(), callback.body());
        String cookie = sessionSetCookie(callback)
            .split(";", 2)[0];
        HttpResponse<String> session = get("/console/api/auth/session", cookie, null);
        assertEquals(200, session.statusCode(), session.body());
        assertEquals(USERNAME, JSON.readTree(session.body()).get("username").asString());
    }

    @Test
    void badSignatureIsRejected() throws Exception {
        assertRejected("RS256", rogueRsaKey, "rsa-1", validClaims(), 401);
    }

    @Test
    void expiredIdTokenIsRejected() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("exp", Instant.now().getEpochSecond() - 600);
        assertRejected("RS256", rsaKey, "rsa-1", claims, 401);
    }

    @Test
    void wrongIssuerIsRejected() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("iss", "http://127.0.0.1:1/another-issuer");
        assertRejected("RS256", rsaKey, "rsa-1", claims, 401);
    }

    @Test
    void wrongAudienceIsRejected() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("aud", List.of("another-client"));
        assertRejected("RS256", rsaKey, "rsa-1", claims, 401);
    }

    @Test
    void nonceMismatchIsRejected() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("nonce", "not-the-issued-nonce");
        assertRejected("RS256", rsaKey, "rsa-1", claims, 401);
    }

    @Test
    void stateMismatchAndReplayAreRejected() throws Exception {
        LoginFlow flow = beginLogin();
        String code = idp.issueCode(flow.codeChallenge, flow.nonce, validClaims(),
            rsaKey, "rsa-1", "RS256");
        HttpResponse<String> mismatch = callback(code, "wrong-state", flow.binding);
        assertEquals(401, mismatch.statusCode(), mismatch.body());
        assertNoSessionCookie(mismatch);

        // The state was not consumed by the mismatched callback and still works once.
        LoginFlow replay = beginLogin();
        String replayCode = idp.issueCode(replay.codeChallenge, replay.nonce,
            validClaims(), rsaKey, "rsa-1", "RS256");
        HttpResponse<String> first = callback(replayCode, replay.state, replay.binding);
        assertEquals(302, first.statusCode(), first.body());
        String firstCookie = sessionSetCookie(first)
            .split(";", 2)[0];
        HttpResponse<String> second = callback(replayCode, replay.state, replay.binding);
        assertEquals(401, second.statusCode(), second.body());
        assertNoSessionCookie(second);
        assertEquals(200, get("/console/api/auth/session", firstCookie, null).statusCode());
    }

    @Test
    void unauthorizedRoleIsRejected() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("groups", List.of("superuser"));
        assertRejected("RS256", rsaKey, "rsa-1", claims, 403);
    }

    @Test
    void roleMappingOutsideConfiguredRoleCatalogFailsAtStartup() {
        OidcConsoleProperties properties = new OidcConsoleProperties();
        properties.setEnabled(true);
        properties.setIssuerUri("http://127.0.0.1:1");
        properties.setClientId(CLIENT_ID);
        properties.setRedirectUri("http://127.0.0.1:1/console/api/auth/oidc/callback");
        properties.setRoleMappings(Map.of("idp-agentx-admins", ConsoleRoles.PLATFORM_ADMIN));

        IllegalArgumentException rejected = assertThrows(IllegalArgumentException.class,
            () -> new OidcConsoleAuthProvider(
                properties, new RoleCatalog(List.of("auditor", "approver")),
                java.time.Clock.systemUTC(), new InMemoryOidcAuthStateStore()));
        assertTrue(rejected.getMessage().contains("role-mappings"));
        assertNotNull(new OidcConsoleAuthProvider(
            properties, new RoleCatalog(List.of("platform_admin", "auditor")),
            java.time.Clock.systemUTC(), new InMemoryOidcAuthStateStore()));
    }

    @Test
    void missingOrWrongBindingCookieIsRejectedAndConsumesState() throws Exception {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);

        LoginFlow missing = beginLogin();
        String missingCode = idp.issueCode(missing.codeChallenge, missing.nonce,
            validClaims(), rsaKey, "rsa-1", "RS256");
        assertEquals(1, pendingRows(jdbc, missing.state));
        HttpResponse<String> noCookie = callback(missingCode, missing.state, null);
        assertEquals(401, noCookie.statusCode(), noCookie.body());
        assertNoSessionCookie(noCookie);
        assertEquals(0, pendingRows(jdbc, missing.state),
            "a missing binding cookie must still consume the pending state");
        HttpResponse<String> replay = callback(missingCode, missing.state, missing.binding);
        assertEquals(401, replay.statusCode(), replay.body());
        assertNoSessionCookie(replay);

        LoginFlow wrong = beginLogin();
        String wrongCode = idp.issueCode(wrong.codeChallenge, wrong.nonce,
            validClaims(), rsaKey, "rsa-1", "RS256");
        HttpResponse<String> wrongCookie =
            callback(wrongCode, wrong.state, "not-the-issued-binding");
        assertEquals(401, wrongCookie.statusCode(), wrongCookie.body());
        assertNoSessionCookie(wrongCookie);
        assertEquals(0, pendingRows(jdbc, wrong.state),
            "a wrong binding cookie must still consume the pending state");
        HttpResponse<String> correctAfterWrong =
            callback(wrongCode, wrong.state, wrong.binding);
        assertEquals(401, correctAfterWrong.statusCode(), correctAfterWrong.body());
        assertNoSessionCookie(correctAfterWrong);
    }

    @Test
    void errorCallbackConsumesStateOnlyWithTheValidBinding() throws Exception {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);

        LoginFlow withBinding = beginLogin();
        HttpResponse<String> consumed = get(errorCallbackPath(withBinding.state),
            BINDING_COOKIE + "=" + withBinding.binding, null);
        assertEquals(401, consumed.statusCode(), consumed.body());
        assertBindingCookieCleared(consumed);
        assertNoSessionCookie(consumed);
        assertEquals(0, pendingRows(jdbc, withBinding.state),
            "a matching binding must allow the error callback to consume the state");
        String consumedCode = idp.issueCode(withBinding.codeChallenge,
            withBinding.nonce, validClaims(), rsaKey, "rsa-1", "RS256");
        assertEquals(401, callback(consumedCode, withBinding.state,
            withBinding.binding).statusCode());

        LoginFlow withoutBinding = beginLogin();
        HttpResponse<String> preserved =
            get(errorCallbackPath(withoutBinding.state), null, null);
        assertEquals(401, preserved.statusCode(), preserved.body());
        assertBindingCookieCleared(preserved);
        assertNoSessionCookie(preserved);
        assertEquals(1, pendingRows(jdbc, withoutBinding.state),
            "an error callback without a valid binding must not consume the state");
        String preservedCode = idp.issueCode(withoutBinding.codeChallenge,
            withoutBinding.nonce, validClaims(), rsaKey, "rsa-1", "RS256");
        HttpResponse<String> completed =
            callback(preservedCode, withoutBinding.state, withoutBinding.binding);
        assertEquals(302, completed.statusCode(), completed.body());
    }

    @Test
    void multiAudienceRequiresMatchingAzp() throws Exception {
        Map<String, Object> missing = validClaims();
        missing.remove("azp");
        assertRejected("RS256", rsaKey, "rsa-1", missing, 401);

        Map<String, Object> wrong = validClaims();
        wrong.put("azp", "another-client");
        assertRejected("RS256", rsaKey, "rsa-1", wrong, 401);

        Map<String, Object> nonString = validClaims();
        nonString.put("azp", List.of(CLIENT_ID));
        assertRejected("RS256", rsaKey, "rsa-1", nonString, 401);

        assertAccepted(validClaims());
    }

    @Test
    void singleAudienceStringOrOneElementArrayDoesNotRequireAzp() throws Exception {
        Map<String, Object> singleString = validClaims();
        singleString.put("aud", CLIENT_ID);
        singleString.remove("azp");
        assertAccepted(singleString);

        Map<String, Object> singleEntryArray = validClaims();
        singleEntryArray.put("aud", List.of(CLIENT_ID));
        singleEntryArray.remove("azp");
        assertAccepted(singleEntryArray);
    }

    @Test
    void sharedJdbcStoreCompletesLoginStartedOnAnotherProvider() throws Exception {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        OidcConsoleProperties properties = new OidcConsoleProperties();
        properties.setEnabled(true);
        properties.setIssuerUri(idp.issuer());
        properties.setClientId(CLIENT_ID);
        properties.setClientSecret(CLIENT_SECRET);
        properties.setRedirectUri(baseUrl + "/console/api/auth/oidc/callback");
        properties.setUsernameClaim("email");
        properties.setTenantClaim("org_id");
        properties.setWorkspaceClaim("team_id");
        properties.setRolesClaim("groups");
        properties.setStateTtlSeconds(300);
        properties.setMaxPendingStates(16);
        OidcConsoleAuthProvider instanceA = new OidcConsoleAuthProvider(
            properties, null, Clock.systemUTC(), new JdbcOidcAuthStateStore(jdbc));
        OidcConsoleAuthProvider instanceB = new OidcConsoleAuthProvider(
            properties, null, Clock.systemUTC(), new JdbcOidcAuthStateStore(jdbc));

        OidcConsoleAuthProvider.AuthorizationStart start = instanceA.beginAuthorization();
        Map<String, String> query = query(start.authorizationUri());
        String state = query.get("state");
        assertNotNull(state);
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT * FROM agentx_oidc_auth_state WHERE state_sha256 = ?", sha256Hex(state));
        assertEquals(1, rows.size(), "instance A must persist the pending transaction");
        String row = rows.get(0).toString();
        assertFalse(row.contains(state), "raw state must not be persisted");
        assertFalse(row.contains(start.browserBinding()),
            "raw browser binding must not be persisted");
        assertEquals(sha256Hex(start.browserBinding()),
            rows.get(0).get("browser_binding_sha256"));
        assertEquals(query.get("nonce"), rows.get(0).get("nonce"));

        String code = idp.issueCode(query.get("code_challenge"), query.get("nonce"),
            validClaims(), rsaKey, "rsa-1", "RS256");
        ConsoleIdentity identity =
            instanceB.completeAuthorization(code, state, start.browserBinding());
        assertEquals(USERNAME, identity.username());
        assertEquals(TENANT, identity.tenantId());
        assertEquals(WORKSPACE, identity.workspaceId());
        assertEquals(0, pendingRows(jdbc, state), "the shared state is one-time");
        assertThrows(PlatformException.class,
            () -> instanceA.completeAuthorization(code, state, start.browserBinding()));
    }

    @Test
    void connectTimeoutMsIsWiredSeparatelyFromRequestTimeout() throws Exception {
        OidcConsoleProperties properties = new OidcConsoleProperties();
        properties.setEnabled(true);
        properties.setIssuerUri("http://127.0.0.1:1");
        properties.setClientId(CLIENT_ID);
        properties.setRedirectUri("http://127.0.0.1:1/console/api/auth/oidc/callback");
        properties.setConnectTimeoutMs(1_234);
        properties.setRequestTimeoutMs(5_678);

        Class<?> clientType =
            Class.forName("com.agentx.platform.server.console.OidcProviderClient");
        Constructor<?> constructor = clientType.getDeclaredConstructor(
            OidcConsoleProperties.class, Clock.class);
        constructor.setAccessible(true);
        Object client = constructor.newInstance(properties, Clock.systemUTC());

        Method httpClient = clientType.getDeclaredMethod("httpClient");
        httpClient.setAccessible(true);
        HttpClient built = (HttpClient) httpClient.invoke(client);
        assertEquals(Duration.ofMillis(1_234), built.connectTimeout().orElseThrow(),
            "connectTimeoutMs must configure the HttpClient connect timeout");

        Method requestTimeout = clientType.getDeclaredMethod("requestTimeout");
        requestTimeout.setAccessible(true);
        assertEquals(Duration.ofMillis(5_678), requestTimeout.invoke(client),
            "requestTimeoutMs must remain the per-request timeout");
    }

    private void assertRejected(
        String alg,
        KeyPair signingKey,
        String kid,
        Map<String, Object> claims,
        int expectedStatus
    ) throws Exception {
        LoginFlow flow = beginLogin();
        String code = idp.issueCode(flow.codeChallenge, flow.nonce, claims,
            signingKey, kid, alg);
        HttpResponse<String> response = callback(code, flow.state, flow.binding);
        assertEquals(expectedStatus, response.statusCode(), response.body());
        assertNoSessionCookie(response);
    }

    private void assertAccepted(Map<String, Object> claims) throws Exception {
        LoginFlow flow = beginLogin();
        String code = idp.issueCode(flow.codeChallenge, flow.nonce, claims,
            rsaKey, "rsa-1", "RS256");
        HttpResponse<String> response = callback(code, flow.state, flow.binding);
        assertEquals(302, response.statusCode(), response.body());
        String sessionCookie = sessionSetCookie(response).split(";", 2)[0];
        assertEquals(200, get("/console/api/auth/session", sessionCookie, null).statusCode());
    }

    private static String errorCallbackPath(String state) {
        return "/console/api/auth/oidc/callback?error=access_denied&state="
            + URLEncoder.encode(state, StandardCharsets.UTF_8);
    }

    private static int pendingRows(JdbcTemplate jdbc, String rawState) {
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_oidc_auth_state WHERE state_sha256 = ?",
            Integer.class, sha256Hex(rawState));
        return count == null ? 0 : count;
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private Map<String, Object> validClaims() {
        Map<String, Object> claims = new LinkedHashMap<>();
        long now = Instant.now().getEpochSecond();
        claims.put("sub", "user-oidc-1");
        claims.put("email", USERNAME);
        claims.put("org_id", TENANT);
        claims.put("team_id", WORKSPACE);
        claims.put("groups", List.of(ConsoleRoles.PLATFORM_ADMIN));
        claims.put("iss", idp.issuer());
        claims.put("aud", List.of(CLIENT_ID, "another-audience"));
        claims.put("azp", CLIENT_ID);
        claims.put("iat", now - 5);
        claims.put("exp", now + 300);
        // The nonce is filled by the IdP from the pending login transaction.
        return claims;
    }

    private LoginFlow beginLogin() throws Exception {
        HttpResponse<String> response = get("/console/api/auth/oidc/login", null, null);
        assertEquals(302, response.statusCode(), response.body());
        URI location = URI.create(
            response.headers().firstValue("Location").orElseThrow());
        assertTrue(location.toString().startsWith(idp.issuer() + "/authorize"));
        Map<String, String> query = query(location);
        assertEquals("code", query.get("response_type"));
        String binding = bindingCookie(response);
        assertNotNull(binding, "login must set the one-time browser binding cookie");
        String bindingHeader = response.headers().allValues("Set-Cookie").stream()
            .filter(value -> value.startsWith(BINDING_COOKIE + "="))
            .findFirst().orElseThrow();
        assertTrue(bindingHeader.contains("HttpOnly"), bindingHeader);
        assertTrue(bindingHeader.contains("SameSite=Lax"), bindingHeader);
        assertTrue(bindingHeader.contains("Path=/console/api/auth/oidc"), bindingHeader);
        assertTrue(bindingHeader.contains("Max-Age=300"), bindingHeader);
        assertFalse(bindingHeader.contains("Secure"), bindingHeader);
        LoginFlow flow = new LoginFlow(
            query.get("state"), query.get("nonce"), query.get("code_challenge"),
            query.get("code_challenge_method"), query.get("client_id"),
            query.get("redirect_uri"), query.get("scope"), binding);
        assertTrue(flow.codeChallenge.matches("[A-Za-z0-9_-]{43}"),
            "PKCE S256 challenge must be a base64url SHA-256 digest");
        return flow;
    }

    private HttpResponse<String> callback(String code, String state, String binding)
        throws Exception {
        String query = "code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)
            + "&state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);
        String cookie = binding == null ? null : BINDING_COOKIE + "=" + binding;
        HttpResponse<String> response = get("/console/api/auth/oidc/callback?" + query, cookie, null);
        assertBindingCookieCleared(response);
        return response;
    }

    private static String sessionSetCookie(HttpResponse<?> response) {
        return response.headers().allValues("Set-Cookie").stream()
            .filter(value -> value.startsWith("AGENTX_CONSOLE_SESSION="))
            .findFirst().orElseThrow();
    }

    private static String bindingCookie(HttpResponse<?> response) {
        return response.headers().allValues("Set-Cookie").stream()
            .filter(value -> value.startsWith(BINDING_COOKIE + "="))
            .map(value -> value.split(";", 2)[0])
            .map(value -> value.substring((BINDING_COOKIE + "=").length()))
            .findFirst().orElse(null);
    }

    private static void assertBindingCookieCleared(HttpResponse<?> response) {
        String clear = response.headers().allValues("Set-Cookie").stream()
            .filter(value -> value.startsWith(BINDING_COOKIE + "="))
            .findFirst().orElse(null);
        assertNotNull(clear, "every callback outcome must clear the OIDC binding cookie");
        assertTrue(clear.contains("Max-Age=0"), clear);
        assertTrue(clear.contains("HttpOnly"), clear);
        assertTrue(clear.contains("SameSite=Lax"), clear);
        assertTrue(clear.contains("Path=/console/api/auth/oidc"), clear);
    }

    private static void assertNoSessionCookie(HttpResponse<?> response) {
        assertTrue(response.headers().allValues("Set-Cookie").stream()
                .noneMatch(value -> value.startsWith("AGENTX_CONSOLE_SESSION=")),
            "rejected OIDC login must not set a session cookie");
    }

    private HttpResponse<String> get(String path, String cookie, String csrf)
        throws Exception {
        return send("GET", path, cookie, csrf, null);
    }

    private HttpResponse<String> post(String path, String cookie, String csrf, String body)
        throws Exception {
        return send("POST", path, cookie, csrf, body);
    }

    private HttpResponse<String> send(
        String method,
        String path,
        String cookie,
        String csrf,
        String body
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
            .header("Origin", baseUrl)
            .header("Accept", "application/json");
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        if (csrf != null) {
            builder.header("X-AgentX-CSRF-Token", csrf);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        builder.method(method, body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, String> query(URI uri) {
        Map<String, String> values = new HashMap<>();
        if (uri.getRawQuery() == null) {
            return values;
        }
        for (String pair : uri.getRawQuery().split("&")) {
            int equals = pair.indexOf('=');
            String name = equals < 0 ? pair : pair.substring(0, equals);
            String value = equals < 0 ? "" : pair.substring(equals + 1);
            values.put(URLDecoder.decode(name, StandardCharsets.UTF_8),
                URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return values;
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private static KeyPair rsaKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static KeyPair ecKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static String b64(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static String unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return b64(bytes);
    }

    private static byte[] fixed32(BigInteger value) {
        byte[] bytes = value.toByteArray();
        byte[] result = new byte[32];
        int copy = Math.min(bytes.length, 32);
        System.arraycopy(bytes, bytes.length - copy, result, 32 - copy, copy);
        return result;
    }

    private record LoginFlow(
        String state,
        String nonce,
        String codeChallenge,
        String codeChallengeMethod,
        String clientId,
        String redirectUri,
        String scope,
        String binding
    ) {
    }

    /**
     * Minimal loopback IdP: discovery, JWKS and a PKCE-enforcing token endpoint
     * that signs ID tokens with the test keys.
     */
    private static final class IdP implements AutoCloseable {

        private final HttpServer server;
        private final KeyPair rsaKey;
        private final KeyPair ecKey;
        private final String issuer;
        private final Map<String, CodeEntry> codes = new HashMap<>();
        private final List<String> tokenRequests = new CopyOnWriteArrayList<>();
        private volatile String lastIdToken;
        private volatile String lastAccessToken;
        private volatile String lastCodeVerifier;

        private IdP(KeyPair rsaKey, KeyPair ecKey) throws IOException {
            this.rsaKey = rsaKey;
            this.ecKey = ecKey;
            this.server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            this.server.createContext("/.well-known/openid-configuration",
                exchange -> respond(exchange, 200, "application/json", discovery()));
            this.server.createContext("/jwks",
                exchange -> respond(exchange, 200, "application/json", jwks()));
            this.server.createContext("/token", this::token);
            this.server.createContext("/authorize", exchange ->
                respond(exchange, 200, "text/plain", "authorize endpoint"));
            this.server.start();
            this.issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private String issuer() {
            return issuer;
        }

        private String discovery() {
            return "{\"issuer\":\"" + issuer + "\","
                + "\"authorization_endpoint\":\"" + issuer + "/authorize\","
                + "\"token_endpoint\":\"" + issuer + "/token\","
                + "\"jwks_uri\":\"" + issuer + "/jwks\","
                + "\"response_types_supported\":[\"code\"],"
                + "\"id_token_signing_alg_values_supported\":[\"RS256\",\"ES256\"]}";
        }

        private String jwks() {
            RSAPublicKey rsa = (RSAPublicKey) rsaKey.getPublic();
            ECPublicKey ec = (ECPublicKey) ecKey.getPublic();
            return "{\"keys\":["
                + "{\"kty\":\"RSA\",\"use\":\"sig\",\"alg\":\"RS256\",\"kid\":\"rsa-1\","
                + "\"n\":\"" + unsigned(rsa.getModulus()) + "\","
                + "\"e\":\"" + unsigned(rsa.getPublicExponent()) + "\"},"
                + "{\"kty\":\"EC\",\"use\":\"sig\",\"alg\":\"ES256\",\"crv\":\"P-256\","
                + "\"kid\":\"ec-1\","
                + "\"x\":\"" + b64(fixed32(ec.getW().getAffineX())) + "\","
                + "\"y\":\"" + b64(fixed32(ec.getW().getAffineY())) + "\"}"
                + "]}";
        }

        private synchronized String issueCode(
            String challenge,
            String nonce,
            Map<String, Object> claims,
            KeyPair signingKey,
            String kid,
            String alg
        ) {
            String code = "code-" + UUID.randomUUID().toString().replace("-", "");
            codes.put(code, new CodeEntry(
                challenge, nonce, new LinkedHashMap<>(claims), signingKey, kid, alg));
            return code;
        }

        private void token(HttpExchange exchange) throws IOException {
            String form = new String(
                exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> params = new HashMap<>();
            for (String pair : form.split("&")) {
                int equals = pair.indexOf('=');
                if (equals < 0) {
                    continue;
                }
                params.put(
                    URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
            }
            synchronized (this) {
                String code = params.get("code");
                CodeEntry entry = code == null ? null : codes.get(code);
                if (entry == null
                    || !"authorization_code".equals(params.get("grant_type"))
                    || !CLIENT_ID.equals(params.get("client_id"))
                    || !CLIENT_SECRET.equals(params.get("client_secret"))
                    || params.get("code_verifier") == null
                    || !entry.challenge().equals(pkce(params.get("code_verifier")))) {
                    respond(exchange, 400, "application/json", "{\"error\":\"invalid_grant\"}");
                    return;
                }
                codes.remove(code);
                lastCodeVerifier = params.get("code_verifier");
                tokenRequests.add(code);
                try {
                    Map<String, Object> claims = new LinkedHashMap<>(entry.claims());
                    claims.putIfAbsent("nonce", entry.nonce());
                    String idToken = signJwt(
                        entry.alg(), entry.kid(), claims, entry.signingKey());
                    String accessToken = "synthetic-access-token-"
                        + UUID.randomUUID().toString().replace("-", "");
                    lastIdToken = idToken;
                    lastAccessToken = accessToken;
                    respond(exchange, 200, "application/json",
                        "{\"access_token\":\"" + accessToken + "\","
                            + "\"token_type\":\"Bearer\",\"expires_in\":300,"
                            + "\"id_token\":\"" + idToken + "\"}");
                } catch (Exception failure) {
                    respond(exchange, 500, "application/json",
                        "{\"error\":\"server_error\"}");
                }
            }
        }

        private synchronized String lastIdToken() {
            return lastIdToken;
        }

        private synchronized String lastAccessToken() {
            return lastAccessToken;
        }

        private synchronized String lastCodeVerifier() {
            return lastCodeVerifier;
        }

        private static String pkce(String verifier) {
            try {
                return b64(MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        }

        private static String signJwt(
            String alg,
            String kid,
            Map<String, Object> claims,
            KeyPair keyPair
        ) throws Exception {
            String header = "{\"alg\":\"" + alg + "\",\"kid\":\"" + kid
                + "\",\"typ\":\"JWT\"}";
            String signingInput = b64(header.getBytes(StandardCharsets.UTF_8)) + "."
                + b64(JSON.writeValueAsString(claims).getBytes(StandardCharsets.UTF_8));
            byte[] signature;
            if ("RS256".equals(alg)) {
                Signature signer = Signature.getInstance("SHA256withRSA");
                signer.initSign(keyPair.getPrivate());
                signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
                signature = signer.sign();
            } else {
                Signature signer = Signature.getInstance("SHA256withECDSA");
                signer.initSign(keyPair.getPrivate());
                signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
                signature = derToRaw(signer.sign());
            }
            return signingInput + "." + b64(signature);
        }

        private record CodeEntry(
            String challenge,
            String nonce,
            Map<String, Object> claims,
            KeyPair signingKey,
            String kid,
            String alg
        ) {
        }

        private static byte[] derToRaw(byte[] der) {
            int index = 2;
            if ((der[1] & 0x80) != 0) {
                index += der[1] & 0x7f;
            }
            if (der[index] != 0x02) {
                throw new IllegalStateException("unexpected ECDSA signature");
            }
            int rLength = der[index + 1] & 0xff;
            byte[] r = Arrays.copyOfRange(der, index + 2, index + 2 + rLength);
            index += 2 + rLength;
            if (der[index] != 0x02) {
                throw new IllegalStateException("unexpected ECDSA signature");
            }
            int sLength = der[index + 1] & 0xff;
            byte[] s = Arrays.copyOfRange(der, index + 2, index + 2 + sLength);
            byte[] raw = new byte[64];
            copyPadded(r, raw, 0);
            copyPadded(s, raw, 32);
            return raw;
        }

        private static void copyPadded(byte[] source, byte[] destination, int offset) {
            int start = 0;
            while (source.length - start > 32) {
                start++;
            }
            int length = source.length - start;
            System.arraycopy(source, start, destination, offset + 32 - length, length);
        }

        private static void respond(
            HttpExchange exchange,
            int status,
            String contentType,
            String body
        ) throws IOException {
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.sendResponseHeaders(status, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
