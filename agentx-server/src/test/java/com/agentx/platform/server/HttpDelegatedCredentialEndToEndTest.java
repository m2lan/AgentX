package com.agentx.platform.server;

import com.agentx.platform.connector.http.HttpReadOnlyToolConfig;
import com.agentx.platform.connector.http.HttpReadOnlyToolProvider;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.ConversationHistoryPolicy;
import com.agentx.platform.core.run.InMemoryRunStore;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.InMemorySessionRepository;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;
import com.agentx.platform.runtime.agentscope.AgentScopeRuntime;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cross-module proof that the authenticated run context reaches a host
 * {@link DelegatedCredentialProvider}, whose credential is sent to the
 * configured upstream header and never appears in durable public events.
 */
class HttpDelegatedCredentialEndToEndTest {

    private HttpServer upstream;
    private ExecutorService executor;

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.shutdownNow();
        }
        if (upstream != null) {
            upstream.stop(0);
        }
    }

    @Test
    void readToolUsesDelegatedCredentialResolvedForTheAuthenticatedRunOwner() throws Exception {
        AtomicInteger upstreamCalls = new AtomicInteger();
        AtomicReference<String> receivedAuthorization = new AtomicReference<>();
        upstream = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        upstream.createContext("/customers/42", exchange -> {
            upstreamCalls.incrementAndGet();
            receivedAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = "{\"name\":\"Ada\",\"secret\":\"upstream-raw-result-must-not-leak\"}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        upstream.start();
        int port = upstream.getAddress().getPort();

        AtomicReference<ToolInvocationContext> observedContext = new AtomicReference<>();
        DelegatedCredentialProvider credentialProvider = (context, toolName) -> {
            assertEquals("lookup_customer", toolName);
            observedContext.set(context);
            return java.util.Optional.of(new DelegatedCredential(
                "Bearer " + context.externalUserId() + "-delegated"));
        };
        HttpReadOnlyToolConfig config = new HttpReadOnlyToolConfig(
            "lookup_customer",
            "Delegated customer lookup",
            URI.create("http://127.0.0.1:" + port),
            "/customers/{customerId}",
            Map.of("type", "object", "properties", Map.of("customerId", Map.of("type", "string")),
                "required", List.of("customerId")),
            Map.of(),
            Map.of("X-Trace-Source", "delegation-e2e"),
            "Authorization",
            Set.of("tenant-a"),
            Set.of("workspace-1"),
            Set.of("agent-1"),
            Set.of("alice"),
            Duration.ofSeconds(2),
            Duration.ofSeconds(5),
            65_536);
        HttpReadOnlyToolProvider readProvider =
            new HttpReadOnlyToolProvider(List.of(config), credentialProvider);

        Deque<List<ChatResponse>> script = new ArrayDeque<>();
        script.add(List.of(ChatResponse.builder()
            .id("step-1")
            .content(List.<ContentBlock>of(ToolUseBlock.builder()
                .id("call_delegated_1").name("lookup_customer")
                .input(Map.of("customerId", "42")).build()))
            .finishReason("tool_calls").build()));
        script.add(List.of(ChatResponse.builder()
            .id("step-2")
            .content(List.<ContentBlock>of(TextBlock.builder().text("Customer lookup complete").build()))
            .finishReason("stop").build()));
        Model scriptedModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools,
                                             GenerateOptions options) {
                List<ChatResponse> next = script.poll();
                return next == null
                    ? Flux.error(new IllegalStateException("no script"))
                    : Flux.fromIterable(next);
            }

            @Override
            public String getModelName() {
                return "scripted-delegated-read";
            }
        };
        AgentScopeRuntime runtime =
            new AgentScopeRuntime(scriptedModel, "Use read tools carefully.", 4, 1, readProvider);
        Clock clock = Clock.systemUTC();
        RunStore runs = new InMemoryRunStore();
        SessionService sessions = new SessionService(new InMemorySessionRepository(), clock);
        RunService runService = new RunService(
            sessions, runs, runtime, clock, Duration.ofSeconds(20),
            ConversationHistoryPolicy.defaults(), 0, Duration.ofMillis(50));

        Principal alice = new Principal("tenant-a", "workspace-1", "alice", "agent-1",
            "embed", Instant.now().plusSeconds(600));
        AgentSession session = sessions.create(alice, "delegation-e2e", null);
        AgentRun queued = runService.start(alice, session.sessionId(), "look up customer", null).run();
        AgentRun running = runService.claimForExecution(
            queued.runId(), "delegation-worker", Instant.now().plusSeconds(60));

        executor = Executors.newSingleThreadExecutor();
        Future<AgentRun> execution =
            executor.submit(() -> runService.executeClaimed(running, "delegation-worker"));
        AgentRun finished = execution.get(15, TimeUnit.SECONDS);

        assertEquals(RunStatus.SUCCEEDED, finished.status(), finished.error());
        assertEquals("Customer lookup complete", finished.reply());
        assertEquals(1, upstreamCalls.get());
        assertEquals("Bearer alice-delegated", receivedAuthorization.get());
        assertEquals(
            new ToolInvocationContext(
                queued.runId(), session.sessionId(), "tenant-a", "workspace-1", "alice", "agent-1"),
            observedContext.get());

        List<RunEvent> events = runs.events(queued.runId());
        List<String> types = events.stream().map(RunEvent::type).toList();
        assertTrue(types.contains(RunEventTypes.TOOL_CALL_STARTED));
        assertTrue(types.contains(RunEventTypes.TOOL_CALL_COMPLETED));
        assertTrue(types.contains(RunEventTypes.RUN_COMPLETED));
        String serializedEvents = events.toString();
        assertFalse(serializedEvents.contains("alice-delegated"),
            "delegated credential must never reach public events");
        assertFalse(serializedEvents.contains("upstream-raw-result-must-not-leak"),
            "tool raw result must not reach public events");
    }
}
