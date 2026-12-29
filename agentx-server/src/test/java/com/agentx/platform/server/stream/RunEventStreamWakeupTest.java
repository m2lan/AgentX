package com.agentx.platform.server.stream;

import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.server.AgentxPlatformApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Non-PostgreSQL proof of the SSE wake-up seam on H2: an in-process
 * {@link RunEventWakeup} signal (the same call the PostgreSQL listener makes)
 * wakes an SSE pump well before a deliberately long poll timeout, while the
 * unchanged polling fallback still delivers events with no signal.
 */
class RunEventStreamWakeupTest {

    private static final long POLL_INTERVAL_MS = 2_000L;
    private static final String WORKER = "wakeup-test-worker";
    private static final String SIGNING_SECRET = String.join(
        "-", "wakeup", "test", "synthetic", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "wakeup", "test", "synthetic", "admin", "key", "0123456789", "abcdef");
    private static final Pattern TOKEN = Pattern.compile("\"token\":\"([^\"]+)\"");
    private static final Pattern SESSION_ID = Pattern.compile("\"sessionId\":\"([^\"]+)\"");
    private static final Pattern RUN_ID = Pattern.compile("\"runId\":\"([^\"]+)\"");

    @Test
    void wakeupSignalWakesSseWellBeforePollTimeoutAndPollingStillWorks() throws Exception {
        ConfigurableApplicationContext context =
            new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
                "--server.port=0",
                "--agentx.security.signing-secret=" + SIGNING_SECRET,
                "--agentx.security.admin-key=" + ADMIN_KEY,
                "--agentx.runtime=echo",
                "--agentx.worker.enabled=false",
                "--agentx.stream.poll-interval-ms=" + POLL_INTERVAL_MS,
                "--spring.datasource.url=jdbc:h2:mem:wakeup_"
                    + UUID.randomUUID().toString().replace("-", "")
                    + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "--spring.datasource.username=sa",
                "--spring.datasource.password="
            );
        String runId = null;
        try {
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
                http, base + "/v1/sessions", token, null, "{\"title\":\"wakeup\"}");
            assertEquals(200, sessionResponse.statusCode(), sessionResponse.body());
            String sessionId = extract(SESSION_ID, sessionResponse.body());
            HttpResponse<String> runResponse = post(
                http, base + "/v1/sessions/" + sessionId + "/runs", token, null,
                "{\"message\":\"queued until the test drives events\"}");
            assertEquals(202, runResponse.statusCode(), runResponse.body());
            runId = extract(RUN_ID, runResponse.body());

            RunStore runs = context.getBean(RunStore.class);
            RunEventWakeup wakeup = context.getBean(RunEventWakeup.class);
            try (SseStream sse = new SseStream(
                base + "/v1/runs/" + runId + "/events/stream?after=0", token)) {
                assertNotNull(sse.awaitType("run.queued", Duration.ofSeconds(5)),
                    "initial replay must still start with run.queued");

                long wakeStarted = System.nanoTime();
                runs.markRunning(
                    runId, WORKER, Instant.now(), Instant.now().plusSeconds(300));
                wakeup.signal(runId);
                TimedEvent started =
                    sse.awaitType("run.started", Duration.ofSeconds(5));
                assertNotNull(started, "run.started must wake SSE");
                long wakeLatencyMs = TimeUnit.NANOSECONDS.toMillis(
                    started.receivedNanos - wakeStarted);
                assertTrue(wakeLatencyMs < POLL_INTERVAL_MS / 2,
                    "wake-up signal must beat the poll interval by a wide margin; took "
                        + wakeLatencyMs + " ms");

                long pollStarted = System.nanoTime();
                runs.appendMessageDelta(runId, WORKER, "poll-only", Instant.now());
                TimedEvent polled =
                    sse.awaitType("message.delta", Duration.ofSeconds(8));
                assertNotNull(polled, "polling fallback must still deliver events");
                assertTrue(polled.json.contains("poll-only"), polled.json);
                long pollLatencyMs = TimeUnit.NANOSECONDS.toMillis(
                    polled.receivedNanos - pollStarted);
                assertTrue(pollLatencyMs < POLL_INTERVAL_MS + 4_000,
                    "polling should deliver within a poll cycle; took "
                        + pollLatencyMs + " ms");
            }
        } finally {
            if (runId != null) {
                try {
                    context.getBean(RunStore.class)
                        .succeed(runId, WORKER, "done", Instant.now());
                } catch (RuntimeException ignored) {
                    // Best-effort cleanup; the context closes below.
                }
            }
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

    private record TimedEvent(String type, String json, long receivedNanos) {
    }

    private static final class SseStream implements AutoCloseable {

        private static final Pattern TYPE = Pattern.compile("\"type\":\"([^\"]+)\"");
        private final InputStream body;
        private final BlockingQueue<TimedEvent> events = new LinkedBlockingQueue<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private volatile boolean closed;

        private SseStream(String url, String token) throws Exception {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "text/event-stream")
                .GET()
                .build();
            HttpResponse<InputStream> response = HttpClient.newHttpClient()
                .send(request, HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, response.statusCode(), "SSE stream must open");
            this.body = response.body();
            Thread reader = new Thread(this::read, "sse-wakeup-test-reader");
            reader.setDaemon(true);
            reader.start();
        }

        private void read() {
            try (BufferedReader lines = new BufferedReader(
                new InputStreamReader(body, StandardCharsets.UTF_8))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    if (line.startsWith("data:")) {
                        String json = line.substring("data:".length()).trim();
                        events.add(new TimedEvent(typeOf(json), json, System.nanoTime()));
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
