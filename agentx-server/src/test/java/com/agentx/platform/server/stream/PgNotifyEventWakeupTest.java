package com.agentx.platform.server.stream;

import com.zaxxer.hikari.HikariDataSource;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.server.AgentxPlatformApplication;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real PostgreSQL acceptance for AX-034: with pg-notify enabled an SSE pump is
 * woken well below a deliberately slow poll interval; when the listener is
 * stopped or its connection is terminated, SSE falls back to polling with no
 * lost events and the listener reconnects and re-issues LISTEN on its own.
 *
 * <p>Gated by {@code AGENTX_PG_TEST_URL} like the other PostgreSQL suites.</p>
 */
@EnabledIfEnvironmentVariable(named = "AGENTX_PG_TEST_URL", matches = ".+")
class PgNotifyEventWakeupTest {

    private static final long POLL_INTERVAL_MS = 2_000L;
    private static final long WAKE_LIMIT_MS = POLL_INTERVAL_MS / 2;
    private static final String WORKER = "pg-notify-test-worker";

    private static final String SIGNING_SECRET = String.join(
        "-", "pg", "notify", "acceptance", "synthetic", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "pg", "notify", "acceptance", "synthetic", "admin", "key", "0123456789", "abcdef");

    private static final Pattern TOKEN = Pattern.compile("\"token\":\"([^\"]+)\"");
    private static final Pattern SESSION_ID = Pattern.compile("\"sessionId\":\"([^\"]+)\"");
    private static final Pattern RUN_ID = Pattern.compile("\"runId\":\"([^\"]+)\"");
    private static final Pattern TYPE = Pattern.compile("\"type\":\"([^\"]+)\"");
    private static final Pattern SEQUENCE = Pattern.compile("\"sequence\":(\\d+)");

    private static final HttpClient HTTP = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build();

    private static ConfigurableApplicationContext context;
    private static int port;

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
            "--agentx.worker.enabled=false",
            "--agentx.stream.poll-interval-ms=" + POLL_INTERVAL_MS,
            "--agentx.events.pg-notify.enabled=true",
            "--spring.datasource.url=" + url,
            "--spring.datasource.username=" + user,
            "--spring.datasource.password=" + password,
            "--spring.datasource.hikari.maximum-pool-size=6"
        );
        port = Integer.parseInt(
            context.getEnvironment().getProperty("local.server.port"));
    }

    @AfterAll
    static void stopServer() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void notifyWakesSseBelowPollIntervalAndListenerFailureFallsBackToPolling() throws Exception {
        String base = "http://127.0.0.1:" + port;
        String token = issueToken(base);
        String sessionId = createSession(base, token);
        String runId = createRun(base, token, sessionId);
        RunStore runs = context.getBean(RunStore.class);
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        PgRunEventListener listener = context.getBean(PgRunEventListener.class);
        HikariDataSource hikari = context.getBean(HikariDataSource.class);
        assertTrue(listener.isEnabled());
        await(listener::isListening, 10_000L, "dedicated LISTEN connection did not start");
        await(() -> hikari.getHikariPoolMXBean().getActiveConnections() == 0, 3_000L,
            "the dedicated LISTEN connection must not hold a Hikari business-pool connection");

        try (SseStream sse = new SseStream(
            base + "/v1/runs/" + runId + "/events/stream?after=0", token)) {
            assertNotNull(sse.awaitType("run.queued", Duration.ofSeconds(5)),
                "initial replay must still start with run.queued");

            // 1. A committed event transaction wakes SSE far sooner than 2 s.
            long notificationsBefore = listener.notificationsReceived();
            long wakeStarted = System.nanoTime();
            runs.markRunning(
                runId, WORKER, Instant.now(), Instant.now().plusSeconds(300));
            TimedEvent started = sse.awaitType("run.started", Duration.ofSeconds(8));
            assertNotNull(started, "run.started must reach SSE");
            long wakeLatencyMs = TimeUnit.NANOSECONDS.toMillis(
                started.receivedNanos - wakeStarted);
            assertTrue(wakeLatencyMs < WAKE_LIMIT_MS,
                "NOTIFY wake-up must be clearly below the " + POLL_INTERVAL_MS
                    + " ms poll interval; took " + wakeLatencyMs + " ms");
            assertTrue(listener.notificationsReceived() > notificationsBefore,
                "the wake-up must come from a PostgreSQL notification");

            // 2. Listener stopped: SSE must fall back to polling and lose nothing.
            listener.stop();
            assertFalse(listener.isListening(), "listener must close its dedicated connection");
            await(() -> jdbc.queryForList(
                    "SELECT pid FROM pg_stat_activity "
                        + "WHERE datname = current_database() AND pid <> pg_backend_pid() "
                        + "AND query LIKE 'LISTEN agentx_run_event%'",
                    Integer.class).isEmpty(),
                5_000L, "normal stop must close and UNLISTEN the dedicated connection");
            await(() -> hikari.getHikariPoolMXBean().getActiveConnections() == 0, 3_000L,
                "stopping the listener must not leave a pool connection borrowed");
            long stoppedNotifications = listener.notificationsReceived();
            long downStarted = System.nanoTime();
            runs.appendMessageDelta(runId, WORKER, "while-listener-down-1", Instant.now());
            runs.appendMessageDelta(runId, WORKER, "while-listener-down-2", Instant.now());
            TimedEvent firstDown = sse.awaitType("message.delta", Duration.ofSeconds(8));
            TimedEvent secondDown = sse.awaitType("message.delta", Duration.ofSeconds(8));
            assertNotNull(firstDown, "first delta must be delivered by polling");
            assertNotNull(secondDown, "second delta must be delivered by polling");
            assertTrue(firstDown.json.contains("while-listener-down-1"), firstDown.json);
            assertTrue(secondDown.json.contains("while-listener-down-2"), secondDown.json);
            assertEquals(firstDown.sequence + 1, secondDown.sequence,
                "events must stay complete and ordered");
            assertEquals(stoppedNotifications, listener.notificationsReceived(),
                "no notification can arrive while the listener is stopped");
            long downLatencyMs = TimeUnit.NANOSECONDS.toMillis(
                secondDown.receivedNanos - downStarted);
            assertTrue(downLatencyMs < POLL_INTERVAL_MS + 4_000,
                "polling fallback should deliver within a poll cycle; took "
                    + downLatencyMs + " ms");

            // 3. Restarting re-issues LISTEN and restores fast wake-ups.
            listener.start();
            await(listener::isListening, 10_000L, "listener did not re-issue LISTEN");
            long restartNotifications = listener.notificationsReceived();
            long restartStarted = System.nanoTime();
            runs.appendMessageDelta(runId, WORKER, "after-restart", Instant.now());
            TimedEvent restarted = sse.awaitType("message.delta", Duration.ofSeconds(8));
            assertNotNull(restarted, "delta after listener restart must reach SSE");
            assertTrue(restarted.json.contains("after-restart"), restarted.json);
            long restartLatencyMs = TimeUnit.NANOSECONDS.toMillis(
                restarted.receivedNanos - restartStarted);
            assertTrue(restartLatencyMs < WAKE_LIMIT_MS,
                "re-issued LISTEN should restore sub-poll wake-up; took "
                    + restartLatencyMs + " ms");
            assertTrue(listener.notificationsReceived() > restartNotifications);

            // 4. Server-side connection drop: listener reconnects and re-listens.
            List<Integer> listenerPids = jdbc.queryForList(
                "SELECT pid FROM pg_stat_activity "
                    + "WHERE datname = current_database() AND pid <> pg_backend_pid() "
                    + "AND query LIKE 'LISTEN agentx_run_event%'",
                Integer.class);
            assertEquals(1, listenerPids.size(),
                "exactly one dedicated LISTEN connection must exist: " + listenerPids);
            long reconnectsBefore = listener.reconnectAttempts();
            jdbc.queryForObject(
                "SELECT pg_terminate_backend(?)", Boolean.class, listenerPids.get(0));
            await(() -> listener.reconnectAttempts() > reconnectsBefore, 10_000L,
                "listener did not observe the terminated connection");
            await(listener::isListening, 10_000L,
                "listener did not reconnect and re-issue LISTEN");
            long reconnectNotifications = listener.notificationsReceived();
            long reconnectStarted = System.nanoTime();
            runs.appendMessageDelta(runId, WORKER, "after-reconnect", Instant.now());
            TimedEvent reconnected = sse.awaitType("message.delta", Duration.ofSeconds(8));
            assertNotNull(reconnected, "delta after reconnect must reach SSE");
            assertTrue(reconnected.json.contains("after-reconnect"), reconnected.json);
            long reconnectLatencyMs = TimeUnit.NANOSECONDS.toMillis(
                reconnected.receivedNanos - reconnectStarted);
            assertTrue(reconnectLatencyMs < WAKE_LIMIT_MS,
                "reconnected LISTEN should restore sub-poll wake-up; took "
                    + reconnectLatencyMs + " ms");
            assertTrue(listener.notificationsReceived() > reconnectNotifications);
        } finally {
            try {
                runs.succeed(runId, WORKER, "done", Instant.now());
            } catch (RuntimeException ignored) {
                // Best-effort cleanup; the context closes in @AfterAll.
            }
        }
    }

    private static String issueToken(String base) throws Exception {
        HttpResponse<String> response = HTTP.send(
            HttpRequest.newBuilder(URI.create(base + "/v1/embed-tokens"))
                .header("Content-Type", "application/json")
                .header("X-AgentX-Admin-Key", ADMIN_KEY)
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(
                    "{\"tenantId\":\"tenant-pg\",\"workspaceId\":\"workspace-1\","
                        + "\"externalUserId\":\"pg-notify-user\",\"agentId\":\"agent-1\","
                        + "\"ttlSeconds\":300}"))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return extract(TOKEN, response.body());
    }

    private static String createSession(String base, String token) throws Exception {
        HttpResponse<String> response = post(
            base + "/v1/sessions", token, "{\"title\":\"pg-notify\"}");
        assertEquals(200, response.statusCode(), response.body());
        return extract(SESSION_ID, response.body());
    }

    private static String createRun(String base, String token, String sessionId)
        throws Exception {
        HttpResponse<String> response = post(
            base + "/v1/sessions/" + sessionId + "/runs", token,
            "{\"message\":\"queued until the test drives events\"}");
        assertEquals(202, response.statusCode(), response.body());
        return extract(RUN_ID, response.body());
    }

    private static HttpResponse<String> post(String url, String bearer, String body)
        throws Exception {
        return HTTP.send(
            HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + bearer)
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    }

    private static void await(BooleanSupplier condition, long timeoutMs, String message)
        throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(20L);
        }
        throw new AssertionError(message);
    }

    private static String extract(Pattern pattern, String json) {
        Matcher matcher = pattern.matcher(json);
        if (!matcher.find()) {
            throw new AssertionError("Expected field not found in response: " + json);
        }
        return matcher.group(1);
    }

    private record TimedEvent(String type, String json, long sequence, long receivedNanos) {
    }

    /** Minimal streaming SSE reader that timestamps each data payload. */
    private static final class SseStream implements AutoCloseable {

        private final InputStream body;
        private final Thread reader;
        private final BlockingQueue<TimedEvent> events = new LinkedBlockingQueue<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private volatile boolean closed;

        private SseStream(String url, String token) throws Exception {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "text/event-stream")
                .GET()
                .build();
            HttpResponse<InputStream> response =
                HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, response.statusCode(), "SSE stream must open");
            this.body = response.body();
            this.reader = new Thread(this::read, "sse-pg-notify-test-reader");
            this.reader.setDaemon(true);
            this.reader.start();
        }

        private void read() {
            try (BufferedReader lines = new BufferedReader(
                new InputStreamReader(body, StandardCharsets.UTF_8))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    if (line.startsWith("data:")) {
                        String json = line.substring("data:".length()).trim();
                        events.add(new TimedEvent(
                            typeOf(json), json, sequenceOf(json), System.nanoTime()));
                    }
                }
            } catch (IOException error) {
                if (!closed) {
                    failure.set(error);
                }
            }
        }

        private TimedEvent awaitType(String type, Duration timeout) throws Exception {
            long deadline = System.nanoTime() + timeout.toNanos();
            while (true) {
                Throwable failed = failure.get();
                if (failed != null) {
                    throw new AssertionError("SSE reader failed", failed);
                }
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0L) {
                    return null;
                }
                TimedEvent event = events.poll(
                    Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(50)),
                    TimeUnit.NANOSECONDS);
                if (event != null && event.type().equals(type)) {
                    return event;
                }
            }
        }

        private static String typeOf(String json) {
            Matcher matcher = TYPE.matcher(json);
            return matcher.find() ? matcher.group(1) : "";
        }

        private static long sequenceOf(String json) {
            Matcher matcher = SEQUENCE.matcher(json);
            return matcher.find() ? Long.parseLong(matcher.group(1)) : -1L;
        }

        @Override
        public void close() {
            closed = true;
            try {
                body.close();
            } catch (IOException ignored) {
                // The servlet container may already have ended the stream.
            }
        }
    }
}
