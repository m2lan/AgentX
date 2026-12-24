package com.agentx.platform.server;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end HTTP + worker acceptance against a real PostgreSQL database.
 * Runs only when AGENTX_PG_TEST_URL is provided.
 */
@EnabledIfEnvironmentVariable(named = "AGENTX_PG_TEST_URL", matches = ".+")
class PostgresServerApiAcceptanceTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "postgres", "acceptance", "synthetic", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "postgres", "acceptance", "synthetic", "admin", "key", "0123456789", "abcdef");

    private static ConfigurableApplicationContext context;
    private static int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void startServer() throws Exception {
        String url = System.getenv("AGENTX_PG_TEST_URL");
        String user = System.getenv("AGENTX_PG_TEST_USER");
        String password = System.getenv("AGENTX_PG_TEST_PASSWORD");
        try (Connection connection = DriverManager.getConnection(url, user, password);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS public CASCADE");
            statement.execute("CREATE SCHEMA public");
        }

        context = new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
            "--server.port=0",
            "--server.shutdown=immediate",
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.runtime=echo",
            "--agentx.worker.enabled=true",
            "--agentx.worker.poll-interval-ms=30",
            "--spring.datasource.url=" + url,
            "--spring.datasource.username=" + user,
            "--spring.datasource.password=" + password,
            "--spring.datasource.hikari.maximum-pool-size=6"
        );
        port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }

    @AfterAll
    static void stopServer() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void fullHttpAndWorkerLifecycleWorksOnRealPostgres() throws Exception {
        HttpResponse<String> tokenResponse = http.send(HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/v1/embed-tokens"))
            .header("X-AgentX-Admin-Key", ADMIN_KEY)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(
                "{\"tenantId\":\"tenant-a\",\"workspaceId\":\"workspace-1\","
                    + "\"externalUserId\":\"pg-user\",\"agentId\":\"agent-1\",\"ttlSeconds\":300}"))
            .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, tokenResponse.statusCode(), tokenResponse.body());
        String token = extractJsonString(tokenResponse.body(), "token");

        HttpResponse<String> session = send("POST", "/v1/sessions", token, "{\"title\":\"pg\"}", null);
        assertEquals(200, session.statusCode(), session.body());
        String sessionId = extractJsonString(session.body(), "sessionId");

        HttpResponse<String> first = send(
            "POST", "/v1/sessions/" + sessionId + "/runs", token,
            "{\"message\":\"hello postgres\"}", "pg-key-1");
        assertEquals(202, first.statusCode(), first.body());
        String runId = extractJsonString(first.body(), "runId");

        HttpResponse<String> duplicate = send(
            "POST", "/v1/sessions/" + sessionId + "/runs", token,
            "{\"message\":\"hello postgres\"}", "pg-key-1");
        assertEquals(200, duplicate.statusCode(), duplicate.body());
        assertEquals(runId, extractJsonString(duplicate.body(), "runId"));

        long deadline = System.nanoTime() + 15_000_000_000L;
        HttpResponse<String> runView = null;
        while (System.nanoTime() < deadline) {
            runView = send("GET", "/v1/runs/" + runId, token, null, null);
            assertEquals(200, runView.statusCode(), runView.body());
            if (runView.body().contains("\"status\":\"succeeded\"")) {
                break;
            }
            Thread.sleep(50);
        }
        assertTrue(runView.body().contains("\"status\":\"succeeded\""), runView.body());
        assertTrue(runView.body().contains("AgentX echo: hello postgres"), runView.body());

        HttpResponse<String> sse = send(
            "GET", "/v1/runs/" + runId + "/events/stream?after=0", token, null, null);
        assertEquals(200, sse.statusCode());
        assertTrue(sse.body().contains("\"type\":\"run.queued\""), sse.body());
        assertTrue(sse.body().contains("\"type\":\"run.started\""), sse.body());
        assertTrue(sse.body().contains("\"type\":\"run.completed\""), sse.body());
    }

    private HttpResponse<String> send(
        String method,
        String path,
        String token,
        String body,
        String idempotencyKey
    ) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token)
            .timeout(java.time.Duration.ofSeconds(10));
        if (idempotencyKey != null) {
            builder.header("Idempotency-Key", idempotencyKey);
        }
        if ("POST".equals(method)) {
            builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body == null ? "{}" : body));
        } else {
            builder.GET();
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String extractJsonString(String json, String field) {
        String needle = "\"" + field + "\":\"";
        int start = json.indexOf(needle);
        assertTrue(start >= 0, "missing field " + field + " in " + json);
        int from = start + needle.length();
        int end = json.indexOf('"', from);
        return json.substring(from, end);
    }
}
