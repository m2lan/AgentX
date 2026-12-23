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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Starts the service without a worker so queued-state control is deterministic.
 */
class QueuedRunControlTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "queued", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "queued", "test", "admin", "key", "0123456789", "abcdef");
    private static final Pattern TOKEN = Pattern.compile("\"token\":\"([^\"]+)\"");
    private static final Pattern SESSION_ID = Pattern.compile("\"sessionId\":\"([^\"]+)\"");
    private static final Pattern RUN_ID = Pattern.compile("\"runId\":\"([^\"]+)\"");

    private static ConfigurableApplicationContext context;
    private static int port;
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @BeforeAll
    static void startPlatform() {
        context = new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
            "--server.port=0",
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.worker.enabled=false",
            "--agentx.stream.poll-interval-ms=20",
            "--spring.datasource.url=jdbc:h2:mem:queued_control_test;MODE=PostgreSQL;"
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
    void idempotencyKeyReplaysTheQueuedRunAndRejectsDifferentInput() throws Exception {
        String token = issueToken();
        String sessionId = createSession(token);

        HttpResponse<String> first = startRun(token, sessionId, "hello", "retry-42");
        HttpResponse<String> replay = startRun(token, sessionId, "hello", "retry-42");
        HttpResponse<String> changed = startRun(token, sessionId, "different", "retry-42");

        assertEquals(202, first.statusCode(), first.body());
        assertEquals(200, replay.statusCode(), replay.body());
        assertEquals(extract(RUN_ID, first.body()), extract(RUN_ID, replay.body()));
        assertEquals(409, changed.statusCode(), changed.body());
        assertTrue(changed.body().contains("Idempotency-Key"));
        assertTrue(first.body().contains("\"status\":\"queued\""));
    }

    @Test
    void cancelQueuedRunIsIdempotentAndEndsTheSseStream() throws Exception {
        String token = issueToken();
        String sessionId = createSession(token);
        String runId = extract(RUN_ID, startRun(token, sessionId, "waiting", null).body());

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<List<String>> streamed;
        try {
            streamed = executor.submit(() -> readSse(token, runId));
            Thread.sleep(200);

            HttpResponse<String> cancel = send("POST", "/v1/runs/" + runId + "/cancel", token, null);
            assertEquals(200, cancel.statusCode(), cancel.body());
            assertTrue(cancel.body().contains("\"status\":\"cancelled\""));
            assertTrue(cancel.body().contains("\"completedAt\":\""));

            HttpResponse<String> cancelAgain = send("POST", "/v1/runs/" + runId + "/cancel", token, null);
            assertEquals(200, cancelAgain.statusCode(), cancelAgain.body());
            assertTrue(cancelAgain.body().contains("\"status\":\"cancelled\""));

            List<String> dataLines = streamed.get(10, TimeUnit.SECONDS);
            assertTrue(dataLines.stream().anyMatch(line -> line.contains("\"type\":\"run.queued\"")));
            assertTrue(dataLines.stream().anyMatch(line -> line.contains("\"type\":\"run.cancelled\"")));
            assertTrue(dataLines.stream().noneMatch(line -> line.contains("\"type\":\"run.completed\"")));
        } finally {
            executor.shutdownNow();
        }

        HttpResponse<String> events = send("GET", "/v1/runs/" + runId + "/events", token, null);
        assertEquals(2, countOccurrences(events.body(), "\"type\":\""));
        assertTrue(events.body().contains("\"type\":\"run.cancelled\""));
    }

    private static String issueToken() throws Exception {
        String body = "{\"tenantId\":\"tenant-a\",\"workspaceId\":\"workspace-1\","
            + "\"externalUserId\":\"alice\",\"agentId\":\"agent-1\",\"ttlSeconds\":60}";
        HttpRequest request = HttpRequest.newBuilder(URI.create(base() + "/v1/embed-tokens"))
            .header("Content-Type", "application/json")
            .header("X-AgentX-Admin-Key", ADMIN_KEY)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return extract(TOKEN, response.body());
    }

    private static String createSession(String token) throws Exception {
        HttpResponse<String> response = send("POST", "/v1/sessions", token, "{\"title\":\"queued\"}");
        assertEquals(200, response.statusCode(), response.body());
        return extract(SESSION_ID, response.body());
    }

    private static HttpResponse<String> startRun(
        String token,
        String sessionId,
        String message,
        String idempotencyKey
    ) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                URI.create(base() + "/v1/sessions/" + sessionId + "/runs"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token);
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        request.POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"" + message + "\"}"));
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static List<String> readSse(String token, String runId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create(base() + "/v1/runs/" + runId + "/events/stream?after=0"))
            .header("Authorization", "Bearer " + token)
            .header("Accept", "text/event-stream")
            .GET()
            .build();
        HttpResponse<Stream<String>> response = HTTP.send(request, HttpResponse.BodyHandlers.ofLines());
        assertEquals(200, response.statusCode());
        try (Stream<String> lines = response.body()) {
            return lines.filter(line -> line.startsWith("data:"))
                .map(line -> line.substring("data:".length()).trim())
                .toList();
        }
    }

    private static HttpResponse<String> send(String method, String path, String token, String body)
        throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base() + path))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token);
        if ("GET".equals(method)) {
            request.GET();
        } else {
            request.method(method, HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static int countOccurrences(String value, String needle) {
        int count = 0;
        int from = 0;
        while ((from = value.indexOf(needle, from)) >= 0) {
            count++;
            from += needle.length();
        }
        return count;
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
