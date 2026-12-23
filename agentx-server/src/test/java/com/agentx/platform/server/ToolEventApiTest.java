package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.runtime.AgentRuntime;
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
        AgentRuntime runtime = request -> Flux.just(
            new RuntimeOutput.ToolCallStarted("call_1", "lookup_customer"),
            new RuntimeOutput.ToolCallCompleted("call_1", "lookup_customer"),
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

        AgentRun run = runs.requireOwned(principal, runId);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!run.status().isTerminal() && System.nanoTime() < deadline) {
            Thread.sleep(50);
            run = runs.requireOwned(principal, runId);
        }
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
        assertTrue(body.contains("\"type\":\"run.completed\""), body);
    }
}
