package com.agentx.platform.server.oauth;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.oauth.OAuthAuthorizationState;
import com.agentx.platform.core.oauth.OAuthUserConnection;
import com.agentx.platform.core.oauth.OAuthUserConnectionStore;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.persistence.jdbc.JdbcOAuthUserConnectionStore;
import com.agentx.platform.persistence.jdbc.JdbcSchemaMigrator;
import com.agentx.platform.protocol.OAuthAuthorizationStartView;
import com.agentx.platform.protocol.OAuthUserConnectionView;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuthUserAuthorizationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-25T05:00:00Z");
    private static final String SECRET =
        "synthetic oauth user connection encryption secret for acceptance tests";
    private static final Principal ALICE = principal("alice");
    private static final Principal BOB = principal("bob");
    private static final ToolInvocationContext ALICE_CONTEXT = new ToolInvocationContext(
        "run_1", "sess_1", "tenant-a", "workspace-1", "alice", "agent-1");
    private static final ToolInvocationContext BOB_CONTEXT = new ToolInvocationContext(
        "run_2", "sess_2", "tenant-a", "workspace-1", "bob", "agent-1");

    private OAuthUserConnectionStore store;
    private OAuthTokenCipher cipher;
    private MutableClock clock;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:user_oauth_" + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        store = new JdbcOAuthUserConnectionStore(jdbc);
        cipher = new OAuthTokenCipher(SECRET);
        clock = new MutableClock(NOW);
    }

    @AfterEach
    void clearInterrupt() {
        Thread.interrupted();
    }

    @Test
    void authorizationCodeFlowConnectsRefreshesAndRevokesForTheBoundPrincipal() throws Exception {
        try (FakeOAuthServer server = new FakeOAuthServer()) {
            OAuthUserAuthorizationService service = service(server);

            assertTrue(service.credentialFor(ALICE_CONTEXT, "lookup_customer").isEmpty());
            assertEquals(0, server.tokenCalls.get());

            OAuthAuthorizationStartView start =
                service.startAuthorization(ALICE, "crm-user");
            assertEquals("crm-user", start.provider());
            assertFalse(start.state().isBlank());
            assertTrue(start.expiresAt().isAfter(NOW));
            String authorizationUrl = start.authorizationUrl();
            assertTrue(authorizationUrl.startsWith(
                "http://127.0.0.1:" + server.port + "/authorize?"), authorizationUrl);
            assertTrue(authorizationUrl.contains("response_type=code"), authorizationUrl);
            assertTrue(authorizationUrl.contains("client_id=client-id"), authorizationUrl);
            assertTrue(authorizationUrl.contains("redirect_uri="
                + URLEncoder.encode("http://localhost/callback", StandardCharsets.UTF_8)));
            assertTrue(authorizationUrl.contains("scope=crm.read"), authorizationUrl);
            assertTrue(authorizationUrl.contains("state=" + start.state()), authorizationUrl);
            assertTrue(authorizationUrl.contains("code_challenge_method=S256"), authorizationUrl);

            OAuthAuthorizationState state = store.findState(start.state()).orElseThrow();
            assertEquals("crm-user", state.provider());
            assertEquals("alice", state.externalUserId());
            assertEquals("http://localhost/callback", state.redirectUri());
            assertTrue(state.codeVerifier().length() >= 43);
            assertEquals(pkceChallenge(state.codeVerifier()),
                queryParameter(authorizationUrl, "code_challenge"));

            PlatformException wrongUser = assertThrows(PlatformException.class,
                () -> service.completeAuthorization(
                    BOB, "crm-user", start.state(), "auth-code-1"));
            assertEquals(PlatformException.Code.INVALID_REQUEST, wrongUser.code());
            assertTrue(store.findState(start.state()).isPresent(),
                "a mismatched principal must not consume the state");

            OAuthUserConnectionView connected = service.completeAuthorization(
                ALICE, "crm-user", start.state(), "auth-code-1");
            assertTrue(connected.connected());
            assertEquals("crm-user", connected.provider());
            assertEquals(1, server.tokenCalls.get());
            Map<String, String> exchange = parseForm(server.tokenBodies.get(0));
            assertEquals("authorization_code", exchange.get("grant_type"));
            assertEquals("auth-code-1", exchange.get("code"));
            assertEquals(state.codeVerifier(), exchange.get("code_verifier"));
            assertEquals("http://localhost/callback", exchange.get("redirect_uri"));
            assertEquals("Basic " + Base64.getEncoder().encodeToString(
                    "client-id:client-secret".getBytes(StandardCharsets.UTF_8)),
                server.tokenAuthorizations.get(0));
            assertTrue(store.findState(start.state()).isEmpty());

            OAuthUserConnection stored = store.findConnection(
                "crm-user", "tenant-a", "workspace-1", "agent-1", "alice").orElseThrow();
            assertFalse(stored.accessTokenCiphertext().contains("access-1"));
            assertFalse(stored.refreshTokenCiphertext().contains("refresh-1"));
            assertEquals("access-1", cipher.decrypt(stored.accessTokenCiphertext()));
            assertEquals("refresh-1", cipher.decrypt(stored.refreshTokenCiphertext()));

            DelegatedCredential first =
                service.credentialFor(ALICE_CONTEXT, "lookup_customer").orElseThrow();
            assertEquals("Bearer access-1", first.value());
            assertEquals(1, server.tokenCalls.get());
            assertTrue(service.credentialFor(ALICE_CONTEXT, "other_tool").isEmpty());
            assertTrue(service.credentialFor(BOB_CONTEXT, "lookup_customer").isEmpty());
            assertTrue(service.credentialFor(null, "lookup_customer").isEmpty());

            clock.advance(Duration.ofSeconds(56));
            DelegatedCredential refreshed =
                service.credentialFor(ALICE_CONTEXT, "lookup_customer").orElseThrow();
            assertEquals("Bearer access-2", refreshed.value());
            assertEquals(2, server.tokenCalls.get());
            Map<String, String> refresh = parseForm(server.tokenBodies.get(1));
            assertEquals("refresh_token", refresh.get("grant_type"));
            assertEquals("refresh-1", refresh.get("refresh_token"));
            OAuthUserConnection afterRefresh = store.findConnection(
                "crm-user", "tenant-a", "workspace-1", "agent-1", "alice").orElseThrow();
            assertEquals("access-2", cipher.decrypt(afterRefresh.accessTokenCiphertext()));
            assertEquals("refresh-2", cipher.decrypt(afterRefresh.refreshTokenCiphertext()));

            OAuthUserConnectionView revoked = service.revoke(ALICE, "crm-user");
            assertFalse(revoked.connected());
            assertEquals(1, server.revokeCalls.get());
            assertEquals("refresh-2", parseForm(server.revokeBodies.get(0)).get("token"));
            assertEquals("refresh_token",
                parseForm(server.revokeBodies.get(0)).get("token_type_hint"));
            assertTrue(store.findConnection(
                "crm-user", "tenant-a", "workspace-1", "agent-1", "alice").isEmpty());
            assertTrue(service.credentialFor(ALICE_CONTEXT, "lookup_customer").isEmpty());
            assertTrue(service.listConnections(ALICE).isEmpty());

            // A consumed state can never be replayed, and a disconnected user
            // cannot obtain a credential.
            assertThrows(PlatformException.class, () ->
                service.completeAuthorization(ALICE, "crm-user", start.state(), "auth-code-1"));
        }
    }

    @Test
    void expiredStateAndMissingEncryptionKeyFailClosed() throws Exception {
        try (FakeOAuthServer server = new FakeOAuthServer()) {
            OAuthUserAuthorizationService service = service(server);
            OAuthAuthorizationStartView start =
                service.startAuthorization(ALICE, "crm-user");
            clock.advance(Duration.ofMinutes(11));

            PlatformException expired = assertThrows(PlatformException.class,
                () -> service.completeAuthorization(ALICE, "crm-user", start.state(), "auth-code-1"));
            assertEquals(PlatformException.Code.INVALID_REQUEST, expired.code());
            assertTrue(store.findState(start.state()).isEmpty());
            assertEquals(0, server.tokenCalls.get());

            assertThrows(PlatformException.class,
                () -> service.completeAuthorization(ALICE, "crm-user", "missing-state", "x"));
            assertThrows(IllegalArgumentException.class,
                () -> new OAuthTokenCipher("too-short"));
            assertThrows(IllegalArgumentException.class,
                () -> new OAuthTokenCipher(null));
        }
    }

    private OAuthUserAuthorizationService service(FakeOAuthServer server) {
        return new OAuthUserAuthorizationService(
            List.of(new OAuthAuthorizationCodeProviderConfig(
                "crm-user",
                "http://127.0.0.1:" + server.port + "/authorize",
                "http://127.0.0.1:" + server.port + "/token",
                "http://127.0.0.1:" + server.port + "/revoke",
                "client-id",
                "client-secret",
                "http://localhost/callback",
                List.of("crm.read"),
                List.of("lookup_customer"),
                5,
                2_000
            )),
            store,
            cipher,
            clock
        );
    }

    private static Principal principal(String user) {
        return new Principal(
            "tenant-a", "workspace-1", user, "agent-1", "embed",
            NOW.plusSeconds(3_600), Set.of());
    }

    private static String pkceChallenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static String queryParameter(String url, String name) {
        Matcher matcher = Pattern.compile("[?&]" + Pattern.quote(name) + "=([^&]+)")
            .matcher(url);
        if (!matcher.find()) {
            throw new AssertionError("Missing query parameter " + name + " in " + url);
        }
        return URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8);
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String pair : body.split("&")) {
            String[] parts = pair.split("=", 2);
            values.put(
                URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : ""
            );
        }
        return values;
    }

    private static final class FakeOAuthServer implements AutoCloseable {

        private final HttpServer server;
        private final int port;
        private final AtomicInteger tokenCalls = new AtomicInteger();
        private final AtomicInteger refreshCalls = new AtomicInteger();
        private final AtomicInteger revokeCalls = new AtomicInteger();
        private final List<String> tokenBodies = new CopyOnWriteArrayList<>();
        private final List<String> tokenAuthorizations = new CopyOnWriteArrayList<>();
        private final List<String> revokeBodies = new CopyOnWriteArrayList<>();

        private FakeOAuthServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/token", exchange -> {
                String body = read(exchange);
                tokenBodies.add(body);
                tokenAuthorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
                tokenCalls.incrementAndGet();
                Map<String, String> form = parseForm(body);
                String response;
                if ("authorization_code".equals(form.get("grant_type"))) {
                    response = "{\"access_token\":\"" + ("acc" + "ess-1")
                        + "\",\"refresh_token\":\"" + ("ref" + "resh-1")
                        + "\",\"token_type\":\"Bearer\",\"expires_in\":60}";
                } else if ("refresh_token".equals(form.get("grant_type"))) {
                    int call = refreshCalls.incrementAndGet();
                    response = "{\"access_token\":\"access-" + (call + 1)
                        + "\",\"refresh_token\":\"refresh-" + (call + 1)
                        + "\",\"token_type\":\"Bearer\",\"expires_in\":60}";
                } else {
                    respond(exchange, 400, "{\"error\":\"unsupported_grant_type\"}");
                    return;
                }
                respond(exchange, 200, response);
            });
            server.createContext("/revoke", exchange -> {
                revokeBodies.add(read(exchange));
                revokeCalls.incrementAndGet();
                respond(exchange, 200, "{}");
            });
            server.start();
            port = server.getAddress().getPort();
        }

        private static String read(HttpExchange exchange) throws IOException {
            return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        }

        private static void respond(HttpExchange exchange, int status, String body)
            throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private static final class MutableClock extends Clock {

        private volatile Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            this.instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
