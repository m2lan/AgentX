package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.ModelUsage;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.session.SessionService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import reactor.core.publisher.Flux;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolEventApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "tool", "events", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "tool", "events", "test", "admin", "key", "0123456789", "abcdef");

    private static ConfigurableApplicationContext context;
    private static int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll
    static void startPlatform() {
        AgentRuntime runtime = request -> "over-budget".equals(request.input())
            ? Flux.just(
                new ModelUsage("call_over_1", "test-model", 10, 5, 0, 0, 0, 0, 15, 0.1),
                new RuntimeOutput.TextDelta("partial "),
                new ModelUsage("call_over_2", "test-model", 15, 10, 0, 0, 0, 0, 25, 0.1),
                new RuntimeOutput.TextDelta("never")
            )
            : Flux.just(
                new RuntimeOutput.ToolCallStarted("call_1", "lookup_customer"),
                new RuntimeOutput.ToolCallCompleted("call_1", "lookup_customer"),
                new ModelUsage("call_usage_1", "test-model", 10, 5, 0, 0, 0, 0, 15, 0.1),
                new RuntimeOutput.TextDelta("Found Ada")
            );
        context = new SpringApplicationBuilder(AgentxPlatformApplication.class)
            .initializers(applicationContext ->
                ((GenericApplicationContext) applicationContext)
                    .registerBean(AgentRuntime.class, () -> runtime))
            .run(
                "--server.port=0",
                "--agentx.runtime=tool-event-test",
                "--agentx.security.signing-secret=" + SIGNING_SECRET,
                "--agentx.security.admin-key=" + ADMIN_KEY,
                "--agentx.worker.poll-interval-ms=20",
                "--agentx.stream.poll-interval-ms=20",
                "--agentx.run.max-total-tokens=20",
                "--spring.datasource.url=jdbc:h2:mem:tool_event_api_test;MODE=PostgreSQL;"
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
    void toolEventsAreSerializedAsPublicDataInJsonAndSse() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String token = tokens.issue(
            "tenant-tool-events", "workspace-1", "alice", "agent-1", 60).value();
        Principal principal = tokens.verify(token);
        String sessionId = context.getBean(SessionService.class)
            .create(principal, "tool events", null).sessionId();
        RunService runs = context.getBean(RunService.class);
        String runId = runs.start(principal, sessionId, "find Ada", "tool-api-test").run().runId();

        AgentRun run = awaitTerminal(runs, principal, runId);
        assertEquals(RunStatus.SUCCEEDED, run.status());
        assertEquals("Found Ada", run.reply());

        URI events = URI.create("http://127.0.0.1:" + port + "/v1/runs/" + runId + "/events");
        HttpResponse<String> json = get(events, token, "application/json");
        assertEquals(200, json.statusCode(), json.body());
        assertToolEvents(json.body());

        URI stream = URI.create("http://127.0.0.1:" + port
            + "/v1/runs/" + runId + "/events/stream?after=0");
        HttpResponse<String> sse = get(stream, token, "text/event-stream");
        assertEquals(200, sse.statusCode(), sse.body());
        assertTrue(sse.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream"));
        assertToolEvents(sse.body());
        assertTrue(sse.body().contains("data:{\"runId\":\"" + runId + "\""));
    }

    @Test
    void tokenBudgetExceededFailsTheRunAndStopsFurtherOutputs() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String token = tokens.issue(
            "tenant-tool-events", "workspace-1", "alice", "agent-1", 60).value();
        Principal principal = tokens.verify(token);
        String sessionId = context.getBean(SessionService.class)
            .create(principal, "budget", null).sessionId();
        RunService runs = context.getBean(RunService.class);
        String runId = runs.start(
            principal, sessionId, "over-budget", "budget-api-test").run().runId();

        AgentRun run = awaitTerminal(runs, principal, runId);

        assertEquals(RunStatus.FAILED, run.status());
        assertEquals("Run token budget exceeded", run.error());
        assertEquals("partial ", run.reply());
        String events = get(
            URI.create("http://127.0.0.1:" + port + "/v1/runs/" + runId + "/events"),
            token, "application/json").body();
        assertEquals(2, occurrences(events, "\"type\":\"model.usage\""));
        assertTrue(events.contains("\"type\":\"run.failed\""), events);
        assertTrue(events.contains("Run token budget exceeded"), events);
    }

    private HttpResponse<String> get(URI uri, String token, String accept) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(10))
            .header("Authorization", "Bearer " + token)
            .header("Accept", accept)
            .GET()
            .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void assertToolEvents(String body) {
        assertTrue(body.contains("\"type\":\"tool.call.started\""), body);
        assertTrue(body.contains("\"type\":\"tool.call.completed\""), body);
        assertTrue(body.contains("\"toolCallId\":\"call_1\""), body);
        assertTrue(body.contains("\"toolName\":\"lookup_customer\""), body);
        assertTrue(body.contains("\"type\":\"model.usage\""), body);
        assertTrue(body.contains("\"modelName\":\"test-model\""), body);
        assertTrue(body.contains("\"totalTokens\":15"), body);
        assertTrue(body.contains("\"type\":\"run.completed\""), body);
    }

    private static AgentRun awaitTerminal(
        RunService runs,
        Principal principal,
        String runId
    ) throws Exception {
        AgentRun run = runs.requireOwned(principal, runId);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!run.status().isTerminal() && System.nanoTime() < deadline) {
            Thread.sleep(50);
            run = runs.requireOwned(principal, runId);
        }
        return run;
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int cursor = 0;
        while ((cursor = text.indexOf(needle, cursor)) >= 0) {
            count++;
            cursor += needle.length();
        }
        return count;
    }
}
