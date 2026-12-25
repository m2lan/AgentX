package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.server.oauth.OAuthUserAuthorizationService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuthUserConnectionApiTest {

    private static final String SIGNING_SECRET =
        "user-oauth-api-signing-secret-0123456789abcdef0123456789";
    private static final String ADMIN_KEY =
        "user-oauth-api-admin-key-0123456789abcdef0123456789";
    private static final String ENCRYPTION_KEY =
        "user-oauth-api-encryption-key-0123456789abcdef0123456789";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static FakeOAuthServer oauth;
    private static ConfigurableApplicationContext context;
    private static int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void startPlatform() throws Exception {
        oauth = new FakeOAuthServer();
        context = new SpringApplicationBuilder(AgentxPlatformApplication.class)
            .run(
                "--server.port=0",
                "--agentx.security.signing-secret=" + SIGNING_SECRET,
                "--agentx.security.admin-key=" + ADMIN_KEY,
                "--agentx.worker.enabled=false",
                "--agentx.oauth.authorization-code.enabled=true",
                "--agentx.oauth.authorization-code.encryption-key=" + ENCRYPTION_KEY,
                "--agentx.oauth.authorization-code.providers[0].name=crm-user",
                "--agentx.oauth.authorization-code.providers[0].authorization-uri="
                    + "http://127.0.0.1:" + oauth.port + "/authorize",
                "--agentx.oauth.authorization-code.providers[0].token-uri="
                    + "http://127.0.0.1:" + oauth.port + "/token",
                "--agentx.oauth.authorization-code.providers[0].revocation-uri="
                    + "http://127.0.0.1:" + oauth.port + "/revoke",
                "--agentx.oauth.authorization-code.providers[0].client-id=client-id",
                "--agentx.oauth.authorization-code.providers[0].client-secret=client-secret",
                "--agentx.oauth.authorization-code.providers[0].redirect-uri="
                    + "http://localhost/callback",
                "--agentx.oauth.authorization-code.providers[0].scopes=crm.read",
                "--agentx.oauth.authorization-code.providers[0].allowed-tools=lookup_customer",
                "--spring.datasource.url=jdbc:h2:mem:user_oauth_api;MODE=PostgreSQL;"
                    + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "--spring.datasource.username=sa",
                "--spring.datasource.password="
            );
        port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }

    @AfterAll
    static void stopPlatform() {
        if (context != null) {
            context.close();
        }
        if (oauth != null) {
            oauth.close();
        }
    }

    @Test
    void hostMediatedFlowUsesBearerScopeAndNeverReturnsTokens() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String aliceToken = tokens.issue(
            "tenant-oauth", "workspace-1", "alice", "agent-1", 120).value();
        String bobToken = tokens.issue(
            "tenant-oauth", "workspace-1", "bob", "agent-1", 120).value();

        HttpResponse<String> unauthenticated = request(
            "POST", "/v1/oauth/user-connections/crm-user/authorize", null, null);
        assertEquals(401, unauthenticated.statusCode(), unauthenticated.body());

        HttpResponse<String> authorize = request(
            "POST", "/v1/oauth/user-connections/crm-user/authorize", aliceToken, null);
        assertEquals(200, authorize.statusCode(), authorize.body());
        JsonNode start = JSON.readTree(authorize.body());
        String state = start.get("state").asString();
        String authorizationUrl = start.get("authorizationUrl").asString();
        assertFalse(state.isBlank());
        assertTrue(authorizationUrl.contains("code_challenge_method=S256"));
        assertTrue(authorizationUrl.contains("state=" + state));
        assertTrue(start.get("expiresAt").asString().contains("T"));

        HttpResponse<String> wrongPrincipal = request(
            "POST", "/v1/oauth/user-connections/crm-user/complete", bobToken,
            "{\"state\":\"" + state + "\",\"code\":\"auth-code-1\"}");
        assertEquals(400, wrongPrincipal.statusCode(), wrongPrincipal.body());
        assertTrue(wrongPrincipal.body().contains("\"code\":\"invalid_request\""));

        HttpResponse<String> complete = request(
            "POST", "/v1/oauth/user-connections/crm-user/complete", aliceToken,
            "{\"state\":\"" + state + "\",\"code\":\"auth-code-1\"}");
        assertEquals(200, complete.statusCode(), complete.body());
        JsonNode connection = JSON.readTree(complete.body());
        assertTrue(connection.get("connected").asBoolean());
        assertEquals("crm-user", connection.get("provider").asString());
        assertFalse(complete.body().contains("access_token"));
        assertFalse(complete.body().contains("refresh_token"));
        assertFalse(complete.body().contains("access-1"));
        assertFalse(complete.body().contains("refresh-1"));
        assertEquals(1, oauth.tokenCalls.get());

        HttpResponse<String> list = request(
            "GET", "/v1/oauth/user-connections", aliceToken, null);
        assertEquals(200, list.statusCode(), list.body());
        assertTrue(list.body().contains("\"provider\":\"crm-user\""), list.body());
        assertFalse(list.body().contains("access-1"));
        assertFalse(list.body().contains("refresh-1"));

        HttpResponse<String> bobList = request(
            "GET", "/v1/oauth/user-connections", bobToken, null);
        assertEquals(200, bobList.statusCode(), bobList.body());
        assertEquals("[]", bobList.body());

        // The state was consumed by complete and cannot be replayed.
        HttpResponse<String> replay = request(
            "POST", "/v1/oauth/user-connections/crm-user/complete", aliceToken,
            "{\"state\":\"" + state + "\",\"code\":\"auth-code-1\"}");
        assertEquals(400, replay.statusCode(), replay.body());

        HttpResponse<String> unknownProvider = request(
            "POST", "/v1/oauth/user-connections/missing/authorize", aliceToken, null);
        assertEquals(404, unknownProvider.statusCode(), unknownProvider.body());

        OAuthUserAuthorizationService service =
            context.getBean(OAuthUserAuthorizationService.class);
        ToolInvocationContext invocation = new ToolInvocationContext(
            "run_1", "sess_1", "tenant-oauth", "workspace-1", "alice", "agent-1");
        assertEquals("Bearer access-1",
            service.credentialFor(invocation, "lookup_customer").orElseThrow().value());
        assertTrue(service.credentialFor(invocation, "other_tool").isEmpty());

        HttpResponse<String> revoke = request(
            "POST", "/v1/oauth/user-connections/crm-user/revoke", aliceToken, null);
        assertEquals(200, revoke.statusCode(), revoke.body());
        assertFalse(JSON.readTree(revoke.body()).get("connected").asBoolean());
        assertEquals(1, oauth.revokeCalls.get());
        assertEquals("refresh-1", form(oauth.revokeBodies.get(0)).get("token"));
        assertEquals("[]", request("GET", "/v1/oauth/user-connections", aliceToken, null).body());
        assertTrue(service.credentialFor(invocation, "lookup_customer").isEmpty());
    }

    private HttpResponse<String> request(
        String method, String path, String bearer, String body
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + port + path));
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        builder.method(method, body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(body));
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, String> form(String body) {
        Map<String, String> values = new java.util.LinkedHashMap<>();
        for (String pair : body.split("&")) {
            String[] parts = pair.split("=", 2);
            values.put(
                java.net.URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                parts.length > 1
                    ? java.net.URLDecoder.decode(parts[1], StandardCharsets.UTF_8)
                    : "");
        }
        return values;
    }

    private static final class FakeOAuthServer implements AutoCloseable {

        private final HttpServer server;
        private final int port;
        private final java.util.concurrent.atomic.AtomicInteger tokenCalls =
            new java.util.concurrent.atomic.AtomicInteger();
        private final java.util.concurrent.atomic.AtomicInteger revokeCalls =
            new java.util.concurrent.atomic.AtomicInteger();
        private final List<String> revokeBodies = new CopyOnWriteArrayList<>();

        private FakeOAuthServer() throws IOException {
            server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/token", exchange -> {
                tokenCalls.incrementAndGet();
                String response = "{\"access_token\":\"" + ("acc" + "ess-1")
                    + "\",\"refresh_token\":\"" + ("ref" + "resh-1")
                    + "\",\"token_type\":\"Bearer\",\"expires_in\":60}";
                respond(exchange, 200, response);
            });
            server.createContext("/revoke", exchange -> {
                revokeBodies.add(new String(
                    exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                revokeCalls.incrementAndGet();
                respond(exchange, 200, "{}");
            });
            server.start();
            port = server.getAddress().getPort();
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
}
