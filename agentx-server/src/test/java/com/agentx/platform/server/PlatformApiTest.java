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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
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
            "--agentx.worker.poll-interval-ms=20",
            "--agentx.worker.concurrency=2",
            "--agentx.stream.poll-interval-ms=20",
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

        HttpResponse<String> renamed = send(
            "POST", "/v1/sessions/" + sessionId + "/rename", aliceToken, null,
            "{\"title\":\"  Renamed follow-up  \"}"
        );
        assertEquals(200, renamed.statusCode(), renamed.body());
        assertTrue(renamed.body().contains("\"title\":\"Renamed follow-up\""));
        assertTrue(send("GET", "/v1/sessions/" + sessionId, aliceToken, null, null)
            .body().contains("\"title\":\"Renamed follow-up\""));
        assertEquals(400, send(
            "GET", "/v1/sessions?updatedAfter=not-a-time", aliceToken, null, null)
            .statusCode());
        assertEquals(400, send(
            "GET", "/v1/sessions?updatedBefore=not-a-time", aliceToken, null, null)
            .statusCode());
        assertEquals(400, send(
            "GET", "/v1/sessions/" + sessionId + "/runs?createdAfter=not-a-time",
            aliceToken, null, null).statusCode());
        assertEquals(400, send(
            "GET", "/v1/sessions/" + sessionId + "/runs?createdBefore=not-a-time",
            aliceToken, null, null).statusCode());
        assertEquals(400, send(
            "GET", "/v1/runs?createdBefore=not-a-time", aliceToken, null, null)
            .statusCode());
        assertEquals(400, send(
            "POST", "/v1/sessions/" + sessionId + "/rename", aliceToken, null,
            "{\"title\":\"   \"}").statusCode());

        HttpResponse<String> createdRun = send(
            "POST", "/v1/sessions/" + sessionId + "/runs", aliceToken, null,
            "{\"message\":\"hello\"}"
        );
        assertEquals(202, createdRun.statusCode(), createdRun.body());
        String runId = extract(RUN_ID, createdRun.body());
        HttpResponse<String> terminal = awaitTerminal(aliceToken, runId);
        assertTrue(terminal.body().contains("\"status\":\"succeeded\""));
        assertTrue(terminal.body().contains("\"reply\":\"AgentX echo: hello\""));
        HttpResponse<String> ownedRuns = send(
            "GET", "/v1/runs?status=succeeded&limit=10", aliceToken, null, null);
        assertEquals(200, ownedRuns.statusCode(), ownedRuns.body());
        assertTrue(ownedRuns.body().contains("\"runId\":\"" + runId + "\""));

        HttpResponse<String> events = send("GET", "/v1/runs/" + runId + "/events", aliceToken, null, null);
        assertEquals(200, events.statusCode(), events.body());
        assertTrue(events.body().contains("\"type\":\"run.queued\""));
        assertTrue(events.body().contains("\"type\":\"message.delta\""));
        assertTrue(events.body().contains("\"type\":\"run.completed\""));
        assertTrue(events.body().contains("\"sequence\":1"));
        HttpResponse<String> filteredEvents = send(
            "GET", "/v1/runs/" + runId + "/events?after=2&type=message.delta",
            aliceToken, null, null);
        assertEquals(200, filteredEvents.statusCode(), filteredEvents.body());
        assertTrue(filteredEvents.body().contains("\"type\":\"message.delta\""));
        assertTrue(!filteredEvents.body().contains("\"type\":\"run.completed\""));
        HttpResponse<String> limitedEvents = send(
            "GET", "/v1/runs/" + runId + "/events?after=2&type=message.delta&limit=1",
            aliceToken, null, null);
        assertEquals(200, limitedEvents.statusCode(), limitedEvents.body());
        assertTrue(limitedEvents.body().contains("\"sequence\":3"));
        assertTrue(!limitedEvents.body().contains("\"sequence\":4"));
        assertEquals("3", limitedEvents.headers()
            .firstValue("X-AgentX-Run-Event-Next-After").orElse(null));
        HttpResponse<String> finalEventPage = send(
            "GET", "/v1/runs/" + runId + "/events?after=3&type=message.delta&limit=50",
            aliceToken, null, null);
        assertEquals(200, finalEventPage.statusCode(), finalEventPage.body());
        assertTrue(finalEventPage.body().contains("\"sequence\":4"));
        assertTrue(finalEventPage.headers()
            .firstValue("X-AgentX-Run-Event-Next-After").isEmpty());
        assertEquals(400, send(
            "GET", "/v1/runs/" + runId + "/events?limit=0",
            aliceToken, null, null).statusCode());
        assertEquals(400, send(
            "GET", "/v1/runs/" + runId + "/events?type=%20",
            aliceToken, null, null).statusCode());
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
        assertEquals(404, send("POST", "/v1/sessions/" + sessionId + "/rename",
            bobToken, null, "{\"title\":\"hijack\"}").statusCode());
        assertEquals(404, send("GET", "/v1/runs/" + runId, bobToken, null, null).statusCode());
        assertEquals(404, send("GET", "/v1/runs/" + runId + "/events", bobToken, null, null).statusCode());
        assertEquals(404, send("GET", "/v1/runs/" + runId + "/events/stream", bobToken, null, null).statusCode());
        assertEquals(404, send("POST", "/v1/runs/" + runId + "/cancel", bobToken, null, "").statusCode());
    }

    @Test
    void sseReplaysStoredEventsAndClosesAtTerminalState() throws Exception {
        String token = issueToken("tenant-sse", "workspace-1", "alice", 60);
        String sessionId = extract(SESSION_ID, send(
            "POST", "/v1/sessions", token, null, "{\"title\":\"SSE\"}"
        ).body());
        String runId = extract(RUN_ID, send(
            "POST", "/v1/sessions/" + sessionId + "/runs", token, null, "{\"message\":\"hello\"}"
        ).body());
        awaitTerminal(token, runId);

        List<String> dataLines = readSse(token, runId + "/events/stream?after=0");

        assertTrue(dataLines.stream().anyMatch(line -> line.contains("\"type\":\"run.queued\"")));
        assertTrue(dataLines.stream().anyMatch(line -> line.contains("\"type\":\"message.delta\"")));
        assertTrue(dataLines.stream().anyMatch(line -> line.contains("\"type\":\"run.completed\"")));
        assertEquals(1, dataLines.stream().filter(line -> line.contains("\"sequence\":1")).count());

        List<String> filteredLines = readSse(
            token, runId + "/events/stream?after=0&type=message.delta");
        assertTrue(!filteredLines.isEmpty());
        assertTrue(filteredLines.stream()
            .allMatch(line -> line.contains("\"type\":\"message.delta\"")));
        assertEquals(400, send(
            "GET", "/v1/runs/" + runId + "/events/stream?type=%20", token, null, null)
            .statusCode());
        HttpResponse<String> sseError = http.send(
            HttpRequest.newBuilder(URI.create(
                    base() + "/v1/runs/" + runId + "/events/stream?type=%20"))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "text/event-stream")
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals(400, sseError.statusCode(), sseError.body());
        assertTrue(sseError.body().contains("\"code\":\"invalid_request\""));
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

    private HttpResponse<String> awaitTerminal(String token, String runId) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            HttpResponse<String> response = send("GET", "/v1/runs/" + runId, token, null, null);
            assertEquals(200, response.statusCode(), response.body());
            if (response.body().contains("\"status\":\"succeeded\"")
                || response.body().contains("\"status\":\"failed\"")
                || response.body().contains("\"status\":\"cancelled\"")) {
                return response;
            }
            Thread.sleep(30);
        }
        throw new AssertionError("Run did not reach a terminal state: " + runId);
    }

    private List<String> readSse(String token, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base() + "/v1/runs/" + path))
            .header("Authorization", "Bearer " + token)
            .header("Accept", "text/event-stream")
            .GET()
            .build();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<List<String>> future = executor.submit(() -> {
                HttpResponse<Stream<String>> response = http.send(
                    request, HttpResponse.BodyHandlers.ofLines());
                assertEquals(200, response.statusCode());
                try (Stream<String> lines = response.body()) {
                    return lines
                        .filter(line -> line.startsWith("data:"))
                        .map(line -> line.substring("data:".length()).trim())
                        .toList();
                }
            });
            return future.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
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
