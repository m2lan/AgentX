package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.ModelUsage;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.session.SessionService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunLimitApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "run", "limit", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "run", "limit", "test", "admin", "key", "0123456789", "abcdef");
    private static final Pattern RUN_ID = Pattern.compile("\"runId\":\"([^\"]+)\"");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static ConfigurableApplicationContext context;
    private static int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void startPlatform() {
        context = new SpringApplicationBuilder(
            LimitTestRuntimeConfiguration.class, AgentxPlatformApplication.class)
            .run(
                "--server.port=0",
                "--agentx.security.signing-secret=" + SIGNING_SECRET,
                "--agentx.security.admin-key=" + ADMIN_KEY,
                "--agentx.runtime=limits-test",
                "--agentx.worker.poll-interval-ms=20",
                "--agentx.worker.concurrency=2",
                "--agentx.limits.run-starts.max=10",
                "--agentx.limits.run-starts.window-seconds=3600",
                "--agentx.limits.tokens.max=25",
                "--agentx.limits.tokens.window-hours=24",
                "--agentx.limits.overrides[0].tenant-id=tenant-limit-override",
                "--agentx.limits.overrides[0].max-run-starts=2",
                "--agentx.limits.overrides[0].max-tokens=5",
                "--agentx.limits.overrides[0].max-cost=0.10",
                "--spring.datasource.url=jdbc:h2:mem:run_limit_api;MODE=PostgreSQL;"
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
    void runStartRateLimitReturns429WhileIdempotentReplayStaysFree() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        SessionService sessions = context.getBean(SessionService.class);
        String aliceToken = tokens.issue(
            "tenant-limit-rate", "workspace-1", "alice", "agent-1", 120).value();
        Principal alice = tokens.verify(aliceToken);
        String sessionId = sessions.create(alice, "rate limit", null).sessionId();

        HttpResponse<String> first = start(aliceToken, sessionId, "limit-key-1", "hello");
        assertEquals(202, first.statusCode(), first.body());
        String firstRunId = runId(first.body());
        HttpResponse<String> replay = start(aliceToken, sessionId, "limit-key-1", "hello");
        assertEquals(200, replay.statusCode(), replay.body());
        assertEquals(firstRunId, runId(replay.body()), "idempotent replay returns the same run");

        HttpResponse<String> second = start(aliceToken, sessionId, "limit-key-2", "hello");
        assertEquals(202, second.statusCode(), second.body());
        assertEquals(firstRunId, runId(start(aliceToken, sessionId, "limit-key-1", "hello").body()));

        // Distinct keys skip the cached limits until the 3600-second window fills.
        for (int i = 3; i <= 10; i++) {
            HttpResponse<String> started = start(
                aliceToken, sessionId, "limit-key-" + i, "hello");
            assertEquals(202, started.statusCode(), "start " + i + ": " + started.body());
        }
        HttpResponse<String> limited = start(aliceToken, sessionId, "limit-key-11", "hello");
        assertEquals(429, limited.statusCode(), limited.body());
        assertTrue(limited.body().contains("\"code\":\"too_many_requests\""), limited.body());
        assertTrue(limited.body().contains("\"message\":\"Run rate limit exceeded\""),
            limited.body());
        assertEquals(200, start(aliceToken, sessionId, "limit-key-1", "hello").statusCode());
        assertEquals(400, start(aliceToken, sessionId, "limit-key-12", "").statusCode(),
            "message validation precedes limit accounting");

        // Limits are per server-resolved principal, not global.
        String bobToken = tokens.issue(
            "tenant-limit-rate", "workspace-1", "bob", "agent-1", 120).value();
        Principal bob = tokens.verify(bobToken);
        String bobSession = sessions.create(bob, "rate limit bob", null).sessionId();
        assertEquals(202, start(bobToken, bobSession, "bob-1", "hello").statusCode());

        // The same external user in another tenant is another scope.
        String otherTenantToken = tokens.issue(
            "tenant-limit-rate-other", "workspace-1", "alice", "agent-1", 120).value();
        Principal otherTenantAlice = tokens.verify(otherTenantToken);
        String otherTenantSession =
            sessions.create(otherTenantAlice, "rate limit other tenant", null).sessionId();
        assertEquals(202,
            start(otherTenantToken, otherTenantSession, "other-1", "hello").statusCode());
    }

    @Test
    void tokenQuotaFailsTheRunThatExceedsItAndBlocksNewStartsForThatPrincipal() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        SessionService sessions = context.getBean(SessionService.class);
        RunService runs = context.getBean(RunService.class);
        String carolToken = tokens.issue(
            "tenant-limit-token", "workspace-1", "carol", "agent-1", 120).value();
        Principal carol = tokens.verify(carolToken);
        String sessionId = sessions.create(carol, "token quota", null).sessionId();

        for (String key : new String[]{"token-1", "token-2"}) {
            HttpResponse<String> response = start(carolToken, sessionId, key, "tokens:10");
            assertEquals(202, response.statusCode(), response.body());
            AgentRun run = awaitTerminal(runs, carol, runId(response.body()));
            assertEquals(RunStatus.SUCCEEDED, run.status(), run.error());
            assertEquals("ok", run.reply());
        }

        HttpResponse<String> third = start(carolToken, sessionId, "token-3", "tokens:10");
        assertEquals(202, third.statusCode(), third.body());
        AgentRun failed = awaitTerminal(runs, carol, runId(third.body()));
        assertEquals(RunStatus.FAILED, failed.status(), failed.reply());
        assertEquals("Run token quota exceeded", failed.error());
        assertEquals(1, runs.events(carol, failed.runId()).stream()
            .filter(event -> "model.usage".equals(event.type())).count(),
            "the provider usage event must be retained before the quota failure");

        HttpResponse<String> blocked = start(carolToken, sessionId, "token-4", "hello");
        assertEquals(429, blocked.statusCode(), blocked.body());
        assertTrue(blocked.body().contains("\"code\":\"too_many_requests\""), blocked.body());
        assertTrue(blocked.body().contains("\"message\":\"Run token quota exceeded\""),
            blocked.body());

        // Another principal is not affected by carol's exhausted quota.
        String daveToken = tokens.issue(
            "tenant-limit-token", "workspace-1", "dave", "agent-1", 120).value();
        Principal dave = tokens.verify(daveToken);
        String daveSession = sessions.create(dave, "token quota dave", null).sessionId();
        assertEquals(202, start(daveToken, daveSession, "dave-1", "hello").statusCode());
    }

    @Test
    void currentQuotaUsageIsSelfScopedSideEffectFreeAndShowsConfiguredWindows() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        SessionService sessions = context.getBean(SessionService.class);
        RunService runs = context.getBean(RunService.class);
        String aliceToken = tokens.issue(
            "tenant-limit-usage", "workspace-1", "usage-alice", "agent-1", 120).value();
        Principal alice = tokens.verify(aliceToken);
        String sessionId = sessions.create(alice, "quota usage", null).sessionId();

        HttpResponse<String> before = currentUsage(aliceToken);
        assertEquals(200, before.statusCode(), before.body());
        JsonNode initial = JSON.readTree(before.body());
        assertEquals(10, initial.get("runStarts").get("limit").asLong());
        assertEquals(0, initial.get("runStarts").get("used").asLong());
        assertEquals(25, initial.get("tokens").get("limit").asLong());
        assertEquals(0, initial.get("tokens").get("used").asLong());
        assertEquals("USD", initial.get("cost").get("currency").asString());
        assertEquals(0, initial.get("cost").get("limit").asLong());
        assertEquals(0, initial.get("cost").get("used").asLong());

        HttpResponse<String> started = start(aliceToken, sessionId, "usage-key-1", "tokens:10");
        assertEquals(202, started.statusCode(), started.body());
        AgentRun completed = awaitTerminal(runs, alice, runId(started.body()));
        assertEquals(RunStatus.SUCCEEDED, completed.status(), completed.error());

        HttpResponse<String> after = currentUsage(aliceToken);
        assertEquals(200, after.statusCode(), after.body());
        JsonNode usage = JSON.readTree(after.body());
        assertEquals(10, usage.get("runStarts").get("limit").asLong());
        assertEquals(1, usage.get("runStarts").get("used").asLong());
        assertEquals(25, usage.get("tokens").get("limit").asLong());
        assertEquals(10, usage.get("tokens").get("used").asLong());
        assertEquals("USD", usage.get("cost").get("currency").asString());
        assertEquals(0, usage.get("cost").get("limit").asLong());
        assertEquals(0, usage.get("cost").get("used").asLong());

        Instant runStart = Instant.parse(usage.get("runStarts").get("windowStart").asString());
        Instant runEnd = Instant.parse(usage.get("runStarts").get("windowEnd").asString());
        Instant tokenStart = Instant.parse(usage.get("tokens").get("windowStart").asString());
        Instant tokenEnd = Instant.parse(usage.get("tokens").get("windowEnd").asString());
        Instant costStart = Instant.parse(usage.get("cost").get("windowStart").asString());
        Instant costEnd = Instant.parse(usage.get("cost").get("windowEnd").asString());
        assertEquals(Duration.ofHours(1), Duration.between(runStart, runEnd));
        assertEquals(0, runStart.toEpochMilli() % 3_600_000);
        assertEquals(Duration.ofHours(24), Duration.between(tokenStart, tokenEnd));
        assertEquals(Duration.ofHours(24), Duration.between(costStart, costEnd));
        assertEquals(tokenStart, costStart);

        // A read-only snapshot never consumes a start or widens to another user.
        assertEquals(1, JSON.readTree(currentUsage(aliceToken).body())
            .get("runStarts").get("used").asLong());
        String bobToken = tokens.issue(
            "tenant-limit-usage", "workspace-1", "usage-bob", "agent-1", 120).value();
        JsonNode bob = JSON.readTree(currentUsage(bobToken).body());
        assertEquals(0, bob.get("runStarts").get("used").asLong());
        assertEquals(0, bob.get("tokens").get("used").asLong());

        HttpResponse<String> unauthenticated = http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/limits/current"))
                .GET().build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals(401, unauthenticated.statusCode(), unauthenticated.body());
    }

    @Test
    void tenantQuotaOverrideChangesEffectiveLimitsAndUsageSnapshot() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        SessionService sessions = context.getBean(SessionService.class);
        RunService runs = context.getBean(RunService.class);
        String token = tokens.issue(
            "tenant-limit-override", "workspace-1", "override-user", "agent-1", 120).value();
        Principal principal = tokens.verify(token);
        String sessionId = sessions.create(principal, "override quota", null).sessionId();

        JsonNode usage = JSON.readTree(currentUsage(token).body());
        assertEquals(2, usage.get("runStarts").get("limit").asLong());
        assertEquals(5, usage.get("tokens").get("limit").asLong());
        assertEquals(0.10, usage.get("cost").get("limit").asDouble(), 1e-12);
        assertEquals("USD", usage.get("cost").get("currency").asString());

        HttpResponse<String> started = start(token, sessionId, "override-1", "tokens:6");
        assertEquals(202, started.statusCode(), started.body());
        AgentRun failed = awaitTerminal(runs, principal, runId(started.body()));
        assertEquals(RunStatus.FAILED, failed.status(), failed.reply());
        assertEquals("Run token quota exceeded", failed.error());
        JsonNode after = JSON.readTree(currentUsage(token).body());
        assertEquals(1, after.get("runStarts").get("used").asLong());
        assertEquals(6, after.get("tokens").get("used").asLong());

        HttpResponse<String> blocked = start(token, sessionId, "override-2", "hello");
        assertEquals(429, blocked.statusCode(), blocked.body());
        assertTrue(blocked.body().contains("Run token quota exceeded"), blocked.body());

        String baseToken = tokens.issue(
            "tenant-limit-override-not-matching", "workspace-1", "override-user", "agent-1", 120)
            .value();
        JsonNode base = JSON.readTree(currentUsage(baseToken).body());
        assertEquals(10, base.get("runStarts").get("limit").asLong());
        assertEquals(25, base.get("tokens").get("limit").asLong());
        assertEquals(0.0, base.get("cost").get("limit").asDouble(), 1e-12);
    }

    private HttpResponse<String> currentUsage(String bearer) throws Exception {
        return http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/limits/current"))
                .header("Authorization", "Bearer " + bearer)
                .GET().build(),
            HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> start(
        String bearer, String sessionId, String idempotencyKey, String message
    ) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/v1/sessions/" + sessionId + "/runs"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + bearer)
            .header("Idempotency-Key", idempotencyKey)
            .POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"" + message + "\"}"));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String runId(String body) {
        Matcher matcher = RUN_ID.matcher(body);
        if (!matcher.find()) {
            throw new AssertionError("Expected runId in response: " + body);
        }
        return matcher.group(1);
    }

    private static AgentRun awaitTerminal(RunService runs, Principal owner, String runId)
        throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        AgentRun run = runs.requireOwned(owner, runId);
        while (!run.status().isTerminal() && System.nanoTime() < deadline) {
            Thread.sleep(20);
            run = runs.requireOwned(owner, runId);
        }
        assertTrue(run.status().isTerminal(),
            "run " + runId + " did not finish; status=" + run.status());
        return run;
    }

    /**
     * Passed explicitly as a source rather than annotated with @Configuration,
     * so other tests' component scans do not discover this test-only runtime.
     */
    static class LimitTestRuntimeConfiguration {

        @Bean
        AgentRuntime limitsTestRuntime() {
            return new AgentRuntime() {
                @Override
                public Flux<RuntimeOutput> stream(RuntimeRequest request) {
                    if (request.input().startsWith("tokens:")) {
                        long tokens = Long.parseLong(request.input().substring("tokens:".length()));
                        return Flux.just(
                            new ModelUsage(
                                "call_" + request.runId(), "limit-test-model",
                                tokens, 0, 0, 0, 0, 0, tokens, 0.1),
                            new RuntimeOutput.TextDelta("ok")
                        );
                    }
                    return Flux.just(new RuntimeOutput.TextDelta("ok"));
                }
            };
        }
    }
}
