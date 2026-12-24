package com.agentx.platform.server;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalService;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.ConversationHistoryPolicy;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.persistence.jdbc.JdbcRunStore;
import com.agentx.platform.persistence.jdbc.JdbcSchemaMigrator;
import com.agentx.platform.persistence.jdbc.JdbcToolApprovalStore;
import com.agentx.platform.connector.http.HttpWriteToolConfig;
import com.agentx.platform.connector.http.HttpWriteToolProvider;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;
import com.agentx.platform.runtime.agentscope.AgentScopeRuntime;
import com.sun.net.httpserver.HttpServer;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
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
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import reactor.core.publisher.Flux;

/**
 * Cross-module end-to-end proof without real model or network egress:
 * AgentScope model -> HttpWriteTool -> approval gate -> real loopback HTTP POST
 * with approvalId as Idempotency-Key -> durable EXECUTED + final model reply.
 */
class HttpWriteEndToEndTest {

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
    void approvedHttpWriteExecutesOnceWithApprovalIdAsIdempotencyHeader() throws Exception {
        AtomicInteger upstreamCalls = new AtomicInteger();
        AtomicReference<String> receivedIdempotency = new AtomicReference<>();
        AtomicReference<String> receivedBody = new AtomicReference<>();
        upstream = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        upstream.createContext("/erp/orders/42/notes", exchange -> {
            upstreamCalls.incrementAndGet();
            receivedIdempotency.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"noteId\":\"n-1\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        upstream.start();
        int port = upstream.getAddress().getPort();

        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:http_write_e2e_" + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        JsonMapper json = JsonMapper.builder().build();
        new JdbcSchemaMigrator(dataSource, jdbc, tx, Clock.systemUTC()).migrate();
        RunStore runs = new JdbcRunStore(jdbc, tx, json);
        var approvalStore = new JdbcToolApprovalStore(jdbc, tx, json);
        Clock clock = Clock.systemUTC();
        ToolApprovalService approvalService = new ToolApprovalService(
            runs, approvalStore, clock, Duration.ofSeconds(10), Duration.ofMillis(20));

        HttpWriteToolConfig writeConfig = new HttpWriteToolConfig(
            "create_order_note", "Create an order note. Requires confirmation.", "POST",
            URI.create("http://127.0.0.1:" + port), "/erp/orders/{orderId}/notes",
            Map.of("type", "object", "properties", Map.of(
                "orderId", Map.of("type", "string"), "text", Map.of("type", "string")),
                "required", List.of("orderId", "text")),
            Map.of(), Map.of("note_text", "text"), Map.of(), "Idempotency-Key",
            Set.of("tenant-a"), Set.of(), Set.of(), Set.of(),
            Duration.ofSeconds(2), Duration.ofSeconds(5), 65536);
        HttpWriteToolProvider writeProvider = new HttpWriteToolProvider(List.of(writeConfig));

        Deque<List<ChatResponse>> script = new ArrayDeque<>();
        script.add(List.of(ChatResponse.builder()
            .id("step-1")
            .content(List.<ContentBlock>of(ToolUseBlock.builder()
                .id("call_http_w1").name("create_order_note")
                .input(Map.of("orderId", "42", "text", "please ship")).build()))
            .finishReason("tool_calls").build()));
        script.add(List.of(ChatResponse.builder()
            .id("step-2")
            .content(List.of(TextBlock.builder().text("Note created").build()))
            .finishReason("stop").build()));
        Model scriptedModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> m, List<ToolSchema> t, GenerateOptions o) {
                List<ChatResponse> next = script.poll();
                return next == null ? Flux.error(new IllegalStateException("no script")) : Flux.fromIterable(next);
            }

            @Override
            public String getModelName() {
                return "scripted-http-write";
            }
        };

        AgentScopeRuntime runtime = new AgentScopeRuntime(
            scriptedModel, "Use write tools carefully.", 4, 1,
            com.agentx.platform.core.tool.ReadOnlyToolProvider.none(), writeProvider, approvalService);
        com.agentx.platform.core.session.SessionRepository sessionRepo =
            new com.agentx.platform.persistence.jdbc.JdbcSessionRepository(jdbc, json);
        SessionService sessionService = new SessionService(sessionRepo, clock);
        RunService runService = new RunService(
            sessionService, runs, runtime, clock, Duration.ofSeconds(20),
            ConversationHistoryPolicy.defaults(), 0, Duration.ofMillis(50));

        Principal alice = new Principal("tenant-a", "workspace-1", "alice", "agent-1",
            "embed", Instant.now().plusSeconds(600));
        AgentSession session = sessionService.create(alice, "e2e", null);
        AgentRun queued = runService.start(alice, session.sessionId(), "add note", null).run();
        AgentRun running = runService.claimForExecution(
            queued.runId(), "e2e-worker", Instant.now().plusSeconds(60));

        executor = Executors.newSingleThreadExecutor();
        Future<AgentRun> execution = executor.submit(() -> runService.executeClaimed(running, "e2e-worker"));

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        ToolApproval pending = null;
        while (System.nanoTime() < deadline) {
            List<ToolApproval> found = approvalService.list(queued.runId());
            if (!found.isEmpty() && found.get(0).status() == ToolApprovalStatus.PENDING) {
                pending = found.get(0);
                break;
            }
            Thread.sleep(20);
        }
        assertNotNull(pending, "write tool call should create a PENDING approval");
        assertEquals(0, upstreamCalls.get(), "upstream write must NOT run before approval");

        approvalService.decide(queued.runId(), pending.approvalId(), true, "alice");
        AgentRun finished = execution.get(15, TimeUnit.SECONDS);

        assertEquals(RunStatus.SUCCEEDED, finished.status(), finished.error());
        assertEquals("Note created", finished.reply());
        assertEquals(1, upstreamCalls.get(), "approved HTTP write executes exactly once");
        assertEquals(pending.approvalId(), receivedIdempotency.get());
        assertTrue(receivedBody.get().contains("please ship"));
        assertEquals(ToolApprovalStatus.EXECUTED, approvalService.list(queued.runId()).get(0).status());

        List<RunEvent> events = runs.events(queued.runId());
        List<String> types = events.stream().map(RunEvent::type).toList();
        assertTrue(types.contains(RunEventTypes.APPROVAL_REQUESTED));
        assertTrue(types.contains(RunEventTypes.APPROVAL_DECIDED));
        assertTrue(types.contains(RunEventTypes.TOOL_CALL_STARTED));
        assertTrue(types.contains(RunEventTypes.TOOL_CALL_COMPLETED));
        assertTrue(types.contains(RunEventTypes.RUN_COMPLETED));
        assertFalse(events.toString().contains("please ship"), "arguments must not leak into public events");
        assertFalse(events.toString().contains("noteId"), "tool raw result must not leak into public events");
    }
}
