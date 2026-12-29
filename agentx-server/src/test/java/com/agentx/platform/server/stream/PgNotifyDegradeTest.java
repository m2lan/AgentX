package com.agentx.platform.server.stream;

import com.agentx.platform.core.event.RunEventNotifier;
import com.agentx.platform.server.AgentxPlatformApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * With {@code agentx.events.pg-notify.enabled=true} on SQLite and H2 the
 * server must not attempt PostgreSQL LISTEN/NOTIFY at all: the notifier stays
 * the no-op port and SSE continues to deliver through database polling.
 */
class PgNotifyDegradeTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "degrade", "test", "synthetic", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "degrade", "test", "synthetic", "admin", "key", "0123456789", "abcdef");
    private static final Pattern TOKEN = Pattern.compile("\"token\":\"([^\"]+)\"");
    private static final Pattern SESSION_ID = Pattern.compile("\"sessionId\":\"([^\"]+)\"");
    private static final Pattern RUN_ID = Pattern.compile("\"runId\":\"([^\"]+)\"");

    @Test
    void h2WithPgNotifyEnabledNeverListensAndStillDeliversSseViaPolling() throws Exception {
        String url = "jdbc:h2:mem:pgnotify_degrade_"
            + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        assertDegradesAndDelivers(url, "sa", "");
    }

    @Test
    void sqliteWithPgNotifyEnabledNeverListensAndStillDeliversSseViaPolling() throws Exception {
        Path database = Path.of(
            "target", "pg-notify-degrade-" + UUID.randomUUID() + ".db").toAbsolutePath();
        try {
            assertDegradesAndDelivers("jdbc:sqlite:" + database, "", "");
        } finally {
            Files.deleteIfExists(database);
        }
    }

    private void assertDegradesAndDelivers(
        String datasourceUrl,
        String username,
        String password
    ) throws Exception {
        ConfigurableApplicationContext context =
            new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
                "--server.port=0",
                "--agentx.security.signing-secret=" + SIGNING_SECRET,
                "--agentx.security.admin-key=" + ADMIN_KEY,
                "--agentx.runtime=echo",
                "--agentx.worker.poll-interval-ms=20",
                "--agentx.stream.poll-interval-ms=20",
                "--agentx.events.pg-notify.enabled=true",
                "--spring.datasource.url=" + datasourceUrl,
                "--spring.datasource.username=" + username,
                "--spring.datasource.password=" + password
            );
        try {
            assertSame(RunEventNotifier.NOOP, context.getBean(RunEventNotifier.class),
                "non-PostgreSQL databases must keep the no-op notifier");
            PgRunEventListener listener = context.getBean(PgRunEventListener.class);
            assertTrue(listener.isEnabled());
            assertFalse(listener.isListening(),
                "SQLite/H2 must never open a LISTEN connection");
            assertFalse(listener.isRunning());
            assertEquals(0L, listener.notificationsReceived());

            int port = Integer.parseInt(
                context.getEnvironment().getProperty("local.server.port"));
            String base = "http://127.0.0.1:" + port;
            HttpClient http = HttpClient.newHttpClient();

            HttpResponse<String> tokenResponse = post(
                http, base + "/v1/embed-tokens", null, ADMIN_KEY,
                "{\"tenantId\":\"tenant-a\",\"workspaceId\":\"workspace-1\","
                    + "\"externalUserId\":\"alice\",\"agentId\":\"agent-1\",\"ttlSeconds\":300}");
            assertEquals(200, tokenResponse.statusCode(), tokenResponse.body());
            String token = extract(TOKEN, tokenResponse.body());

            HttpResponse<String> sessionResponse = post(
                http, base + "/v1/sessions", token, null, "{\"title\":\"degrade\"}");
            assertEquals(200, sessionResponse.statusCode(), sessionResponse.body());
            String sessionId = extract(SESSION_ID, sessionResponse.body());

            HttpResponse<String> runResponse = post(
                http, base + "/v1/sessions/" + sessionId + "/runs", token, null,
                "{\"message\":\"polling still works\"}");
            assertEquals(202, runResponse.statusCode(), runResponse.body());
            String runId = extract(RUN_ID, runResponse.body());

            HttpResponse<String> stream = http.send(
                HttpRequest.newBuilder(URI.create(
                        base + "/v1/runs/" + runId + "/events/stream?after=0"))
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "text/event-stream")
                    .timeout(Duration.ofSeconds(20))
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofString());
            assertEquals(200, stream.statusCode(), stream.body());
            assertTrue(stream.body().contains("\"type\":\"run.queued\""), stream.body());
            assertTrue(stream.body().contains("\"type\":\"run.completed\""), stream.body());
            assertFalse(listener.isListening(), "still polling-only after the run");
        } finally {
            context.close();
        }
    }

    private static HttpResponse<String> post(
        HttpClient http,
        String url,
        String bearer,
        String adminKey,
        String body
    ) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
            .header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(10))
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (adminKey != null) {
            request.header("X-AgentX-Admin-Key", adminKey);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String extract(Pattern pattern, String json) {
        Matcher matcher = pattern.matcher(json);
        if (!matcher.find()) {
            throw new AssertionError("Expected field not found in response: " + json);
        }
        return matcher.group(1);
    }
}
