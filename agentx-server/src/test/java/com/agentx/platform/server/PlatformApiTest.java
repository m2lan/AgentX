package com.agentx.platform.server;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlatformApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "integration", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "integration", "test", "admin", "key", "0123456789", "abcdef");
    private static final Pattern TOKEN = Pattern.compile("\"token\":\"([^\"]+)\"");
    private static final Pattern SESSION_ID = Pattern.compile("\"sessionId\":\"([^\"]+)\"");
    private static final Pattern RUN_ID = Pattern.compile("\"runId\":\"([^\"]+)\"");

    private static ConfigurableApplicationContext context;
    private static int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void startPlatform() {
        context = new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
            "--server.port=0",
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--spring.datasource.url=jdbc:h2:mem:platform_api_test;MODE=PostgreSQL;"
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
    }

    @Test
    void healthEndpointIsPublic() throws Exception {
        HttpResponse<String> response = send("GET", "/healthz", null, null, null);

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("\"status\":\"ok\""));
    }

    @Test
    void embedTokenCreatesOwnedSessionAndRun() throws Exception {
        String aliceToken = issueToken("tenant-a", "workspace-1", "alice", 60);

        HttpResponse<String> createdSession = send(
            "POST", "/v1/sessions", aliceToken, null,
            "{\"title\":\"Follow-up\",\"context\":{\"page\":\"customer:42\"}}"
        );
        assertEquals(200, createdSession.statusCode(), createdSession.body());
        String sessionId = extract(SESSION_ID, createdSession.body());

        HttpResponse<String> createdRun = send(
            "POST", "/v1/sessions/" + sessionId + "/runs", aliceToken, null,
            "{\"message\":\"hello\"}"
        );
        assertEquals(200, createdRun.statusCode(), createdRun.body());
        assertTrue(createdRun.body().contains("\"status\":\"succeeded\""));
        assertTrue(createdRun.body().contains("\"reply\":\"AgentX echo: hello\""));
        String runId = extract(RUN_ID, createdRun.body());

        HttpResponse<String> events = send("GET", "/v1/runs/" + runId + "/events", aliceToken, null, null);
        assertEquals(200, events.statusCode(), events.body());
        assertTrue(events.body().contains("\"type\":\"run.queued\""));
        assertTrue(events.body().contains("\"type\":\"message.delta\""));
        assertTrue(events.body().contains("\"type\":\"run.completed\""));
        assertTrue(events.body().contains("\"sequence\":1"));
    }

    @Test
    void anotherUserCannotReadSessionRunOrEvents() throws Exception {
        String aliceToken = issueToken("tenant-a", "workspace-1", "alice", 60);
        String sessionId = extract(SESSION_ID, send(
            "POST", "/v1/sessions", aliceToken, null, "{\"title\":\"Private\"}"
        ).body());
        String runId = extract(RUN_ID, send(
            "POST", "/v1/sessions/" + sessionId + "/runs", aliceToken, null, "{\"message\":\"secret\"}"
        ).body());

        String bobToken = issueToken("tenant-a", "workspace-1", "bob", 60);
        assertEquals(404, send("GET", "/v1/sessions/" + sessionId, bobToken, null, null).statusCode());
        assertEquals(404, send("GET", "/v1/runs/" + runId, bobToken, null, null).statusCode());
        assertEquals(404, send("GET", "/v1/runs/" + runId + "/events", bobToken, null, null).statusCode());
    }

    @Test
    void missingInvalidOrWrongCredentialsAreRejected() throws Exception {
        assertEquals(401, send("POST", "/v1/sessions", null, null, "{}").statusCode());
        assertEquals(401, send("GET", "/v1/sessions/missing", "not-a-valid-token", null, null).statusCode());

        HttpResponse<String> wrongAdmin = http.send(
            HttpRequest.newBuilder(URI.create(base() + "/v1/embed-tokens"))
                .header("Content-Type", "application/json")
                .header("X-AgentX-Admin-Key", "wrong-admin-key")
                .POST(HttpRequest.BodyPublishers.ofString(tokenBody("tenant-a", "workspace-1", "alice", 60)))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(401, wrongAdmin.statusCode());
    }

    private String issueToken(String tenant, String workspace, String user, int ttl) throws Exception {
        HttpResponse<String> response = http.send(
            HttpRequest.newBuilder(URI.create(base() + "/v1/embed-tokens"))
                .header("Content-Type", "application/json")
                .header("X-AgentX-Admin-Key", ADMIN_KEY)
                .POST(HttpRequest.BodyPublishers.ofString(tokenBody(tenant, workspace, user, ttl)))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, response.statusCode(), response.body());
        return extract(TOKEN, response.body());
    }

    private static String tokenBody(String tenant, String workspace, String user, int ttl) {
        return "{\"tenantId\":\"" + tenant + "\",\"workspaceId\":\"" + workspace + "\","
            + "\"externalUserId\":\"" + user + "\",\"agentId\":\"agent-1\",\"ttlSeconds\":" + ttl + "}";
    }

    private HttpResponse<String> send(
        String method,
        String path,
        String bearer,
        String extraHeaderName,
        String body
    ) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base() + path))
            .header("Content-Type", "application/json");
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (extraHeaderName != null) {
            request.header(extraHeaderName, "irrelevant");
        }
        if ("GET".equals(method)) {
            request.GET();
        } else {
            request.method(method, HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String base() {
        return "http://127.0.0.1:" + port;
    }

    private static String extract(Pattern pattern, String json) {
        Matcher matcher = pattern.matcher(json);
        if (!matcher.find()) {
            throw new AssertionError("Expected field not found in response: " + json);
        }
        return matcher.group(1);
    }
}
