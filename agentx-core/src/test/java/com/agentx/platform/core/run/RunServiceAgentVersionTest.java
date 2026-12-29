package com.agentx.platform.core.run;

import com.agentx.platform.core.agent.AgentCatalog;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.runtime.AgentRunConfiguration;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;
import com.agentx.platform.core.session.InMemorySessionRepository;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.core.tool.ManagedAgentReadOnlyTools;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolResult;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunServiceAgentVersionTest {

    private static final Instant NOW = Instant.parse("2026-12-28T09:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Principal ALICE = new Principal(
        "tenant-a", "workspace-1", "alice", "agent-a", "embed",
        NOW.plusSeconds(3600), Set.of());

    private final InMemorySessionRepository sessionRepository = new InMemorySessionRepository();
    private final SessionService sessions = new SessionService(sessionRepository, CLOCK);
    private final InMemoryRunStore runStore = new InMemoryRunStore();
    private final Map<String, Long> publishedVersions = new HashMap<>();
    private final Map<Long, AgentRunConfiguration> configurations = new HashMap<>();
    private final List<RuntimeRequest> requests =
        Collections.synchronizedList(new ArrayList<>());

    private AgentCatalog catalog() {
        return new AgentCatalog() {
            @Override
            public Optional<AgentRunConfiguration> resolveForStart(
                String tenantId, String workspaceId, String agentId
            ) {
                if (!tenantId.equals("tenant-a") || !workspaceId.equals("workspace-1")
                    || !agentId.equals("agent-a")) {
                    return Optional.empty();
                }
                Long version = publishedVersions.get("a");
                if (version == null) {
                    throw new PlatformException(
                        PlatformException.Code.CONFLICT, "Agent is not published");
                }
                return Optional.of(configurations.get(version));
            }

            @Override
            public Optional<AgentRunConfiguration> findVersion(
                String tenantId, String workspaceId, String agentId, long version
            ) {
                return Optional.ofNullable(configurations.get(version));
            }
        };
    }

    private RunService service() {
        return service(catalog());
    }

    private RunService service(AgentCatalog agentCatalog) {
        return new RunService(
            sessions,
            runStore,
            request -> {
                requests.add(request);
                return Flux.just(new RuntimeOutput.TextDelta("ok"));
            },
            CLOCK,
            Duration.ofSeconds(5),
            ConversationHistoryPolicy.defaults(),
            0,
            Duration.ofMillis(250),
            null,
            null,
            agentCatalog
        );
    }

    private RunService serviceWithRuntime(
        com.agentx.platform.core.runtime.AgentRuntime runtime
    ) {
        return new RunService(
            sessions,
            runStore,
            runtime,
            CLOCK,
            Duration.ofSeconds(5),
            ConversationHistoryPolicy.defaults(),
            0,
            Duration.ofMillis(250),
            null,
            null,
            AgentCatalog.unmanaged()
        );
    }

    private AgentRun startAndRun(RunService service, Principal principal, String sessionId) {
        AgentRun queued = service.start(principal, sessionId, "hello", null).run();
        AgentRun running = service.claimForExecution(
            queued.runId(), "worker-test", NOW.plusSeconds(60));
        return service.executeClaimed(running, "worker-test");
    }

    @Test
    void queuedRunPinsPublishedVersionEvenAfterNewerPublish() {
        configurations.put(1L, AgentRunConfiguration.of(
            1L, "Prompt one", "default", List.of("orders_read")));
        configurations.put(2L, AgentRunConfiguration.of(
            2L, "Prompt two", "default", List.of("mcp_echo")));
        publishedVersions.put("a", 1L);

        String sessionId = sessions.create(ALICE, "managed", null).sessionId();
        RunService service = service();
        AgentRun queuedV1 = service.start(ALICE, sessionId, "first", "idem-1").run();
        assertEquals(1L, queuedV1.agentVersion());

        publishedVersions.put("a", 2L);
        AgentRun queuedV2 = service.start(ALICE, sessionId, "second", "idem-2").run();
        assertEquals(2L, queuedV2.agentVersion());

        AgentRun ranV1 = service.executeClaimed(
            service.claimForExecution(queuedV1.runId(), "worker-test", NOW.plusSeconds(60)),
            "worker-test");
        AgentRun ranV2 = service.executeClaimed(
            service.claimForExecution(queuedV2.runId(), "worker-test", NOW.plusSeconds(60)),
            "worker-test");
        assertEquals(RunStatus.SUCCEEDED, ranV1.status());
        assertEquals(RunStatus.SUCCEEDED, ranV2.status());
        assertEquals(2, requests.size());
        assertEquals("Prompt one", requests.get(0).agentConfig().systemPrompt());
        assertEquals(Set.of("orders_read"), requests.get(0).agentConfig().readOnlyToolNames());
        assertEquals("Prompt two", requests.get(1).agentConfig().systemPrompt());
        assertEquals(Set.of("mcp_echo"), requests.get(1).agentConfig().readOnlyToolNames());
        assertEquals(1L, requests.get(0).agentConfig().version());
        assertEquals(2L, requests.get(1).agentConfig().version());

        RunStartResult replay = service.start(ALICE, sessionId, "first", "idem-1");
        assertEquals(false, replay.created());
        assertEquals(queuedV1.runId(), replay.run().runId());
        assertEquals(1L, replay.run().agentVersion());

        UserRunView view = new UserRunView(ranV1.agentVersion());
        assertEquals(1L, view.agentVersion());
    }

    @Test
    void managedButUnpublishedAgentFailsClosedWithoutCreatingRun() {
        // No published version exists for agent-a.
        String sessionId = sessions.create(ALICE, "unpublished", null).sessionId();
        RunService service = service();
        PlatformException error = assertThrows(PlatformException.class,
            () -> service.start(ALICE, sessionId, "hello", null));
        assertEquals(PlatformException.Code.CONFLICT, error.code());
        assertTrue(error.getMessage().contains("not published"));
        assertTrue(runStore.findQueuedRunIds(10).isEmpty());
    }

    @Test
    void unmanagedLegacyRunKeepsGlobalConfiguration() {
        // Principal with a different agent id has no managed definition.
        Principal legacy = new Principal(
            "tenant-a", "workspace-1", "alice", "legacy-agent", "embed",
            NOW.plusSeconds(3600), Set.of());
        String sessionId = sessions.create(legacy, "legacy", null).sessionId();
        AgentRun run = startAndRun(service(), legacy, sessionId);
        assertEquals(RunStatus.SUCCEEDED, run.status());
        assertNull(run.agentVersion());
        assertNull(requests.get(0).agentConfig());
    }

    @Test
    void missingPinnedVersionFailsRunInsteadOfFallingBack() {
        configurations.put(1L, AgentRunConfiguration.of(
            1L, "Prompt one", "default", List.of()));
        publishedVersions.put("a", 1L);
        String sessionId = sessions.create(ALICE, "missing-version", null).sessionId();
        RunService service = service();
        AgentRun queued = service.start(ALICE, sessionId, "hello", null).run();
        configurations.remove(1L);
        AgentRun failed = service.executeClaimed(
            service.claimForExecution(queued.runId(), "worker-test", NOW.plusSeconds(60)),
            "worker-test");
        assertEquals(RunStatus.FAILED, failed.status());
        assertEquals("Agent configuration is not available", failed.error());
        assertTrue(requests.isEmpty());
    }

    @Test
    void readOnlyToolsAreIntersectedWithPublishedBinding() {
        AgentRunConfiguration configuration = AgentRunConfiguration.of(
            3L, "Managed prompt", "default", List.of("orders_read"));
        RuntimeRequest request = new RuntimeRequest(
            "run-1", "session-1", "tenant-a", "workspace-1", "alice", "agent-a",
            "hello", Map.of(), List.of(), Set.of(), configuration);
        ReadOnlyToolProvider provider = candidate -> List.of(
            tool("orders_read"), tool("mcp_echo"));
        List<ReadOnlyTool> tools = ManagedAgentReadOnlyTools.enforce(provider).toolsFor(request);
        assertEquals(List.of("orders_read"),
            tools.stream().map(tool -> tool.descriptor().name()).toList());

        AgentRunConfiguration empty = AgentRunConfiguration.of(
            4L, "Managed prompt", "default", List.of());
        RuntimeRequest emptyRequest = new RuntimeRequest(
            "run-2", "session-1", "tenant-a", "workspace-1", "alice", "agent-a",
            "hello", Map.of(), List.of(), Set.of(), empty);
        assertTrue(ManagedAgentReadOnlyTools.enforce(provider).toolsFor(emptyRequest).isEmpty());

        // Revoked connector/tool: the current provider no longer exposes the
        // bound tool, so the intersection must be empty even after publishing.
        ReadOnlyToolProvider revokedProvider = candidate -> List.of(tool("mcp_echo"));
        assertTrue(ManagedAgentReadOnlyTools.enforce(revokedProvider)
            .toolsFor(request).isEmpty());

        RuntimeRequest legacy = new RuntimeRequest(
            "run-3", "session-1", "tenant-a", "workspace-1", "alice", "legacy",
            "hello", Map.of(), List.of(), Set.of());
        assertEquals(2, ManagedAgentReadOnlyTools.enforce(provider).toolsFor(legacy).size());
    }

    @Test
    void concurrentRunsOfTwoAgentsNeverSharePublishedPromptOrTools() throws Exception {
        AgentRunConfiguration a = AgentRunConfiguration.of(
            1L, "Prompt for A", "default", List.of("orders_read"));
        AgentRunConfiguration b = AgentRunConfiguration.of(
            1L, "Prompt for B", "default", List.of("mcp_echo"));
        AgentCatalog catalog = new AgentCatalog() {
            @Override
            public Optional<AgentRunConfiguration> resolveForStart(
                String tenantId, String workspaceId, String agentId
            ) {
                if ("agent-a".equals(agentId)) return Optional.of(a);
                if ("agent-b".equals(agentId)) return Optional.of(b);
                return Optional.empty();
            }

            @Override
            public Optional<AgentRunConfiguration> findVersion(
                String tenantId, String workspaceId, String agentId, long version
            ) {
                if (version != 1L) return Optional.empty();
                if ("agent-a".equals(agentId)) return Optional.of(a);
                if ("agent-b".equals(agentId)) return Optional.of(b);
                return Optional.empty();
            }
        };
        Principal bob = new Principal(
            "tenant-a", "workspace-1", "bob", "agent-b", "embed",
            NOW.plusSeconds(3600), Set.of());
        String sessionA = sessions.create(ALICE, "A", null).sessionId();
        String sessionB = sessions.create(bob, "B", null).sessionId();
        RunService service = service(catalog);
        AgentRun queuedA = service.start(ALICE, sessionA, "hello A", null).run();
        AgentRun queuedB = service.start(bob, sessionB, "hello B", null).run();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<AgentRun> futureA = executor.submit(() -> service.executeClaimed(
                service.claimForExecution(queuedA.runId(), "worker-a", NOW.plusSeconds(60)),
                "worker-a"));
            Future<AgentRun> futureB = executor.submit(() -> service.executeClaimed(
                service.claimForExecution(queuedB.runId(), "worker-b", NOW.plusSeconds(60)),
                "worker-b"));
            assertEquals(RunStatus.SUCCEEDED, futureA.get(10, TimeUnit.SECONDS).status());
            assertEquals(RunStatus.SUCCEEDED, futureB.get(10, TimeUnit.SECONDS).status());
        } finally {
            executor.shutdownNow();
        }
        synchronized (requests) {
            assertEquals(2, requests.size());
            RuntimeRequest requestA = requests.stream()
                .filter(request -> "agent-a".equals(request.agentId()))
                .findFirst().orElseThrow();
            RuntimeRequest requestB = requests.stream()
                .filter(request -> "agent-b".equals(request.agentId()))
                .findFirst().orElseThrow();
            assertEquals("Prompt for A", requestA.agentConfig().systemPrompt());
            assertEquals(Set.of("orders_read"), requestA.agentConfig().readOnlyToolNames());
            assertEquals("Prompt for B", requestB.agentConfig().systemPrompt());
            assertEquals(Set.of("mcp_echo"), requestB.agentConfig().readOnlyToolNames());
        }
    }

    @Test
    void retrievalEventAndCitationsArePersistedAsBoundedMetadata() {
        RetrievalCitation citation = new RetrievalCitation(
            "kb-a", "doc-1", "Orders.md", "chunk-1", "parent-1",
            "Orders > Status", "line:10-12", 0.8, "订单状态说明");
        RunService service = serviceWithRuntime(request -> Flux.just(
            new RuntimeOutput.RetrievalCompleted("call_retrieval", List.of(citation)),
            new RuntimeOutput.TextDelta("cited answer")));
        Principal legacy = new Principal(
            "tenant-a", "workspace-1", "alice", "legacy-agent", "embed",
            NOW.plusSeconds(3600), Set.of("employee"));
        String sessionId = sessions.create(legacy, "retrieval", null).sessionId();
        AgentRun queued = service.start(legacy, sessionId, "answer with sources", null).run();
        AgentRun running = service.claimForExecution(
            queued.runId(), "worker-test", NOW.plusSeconds(60));
        AgentRun completed = service.executeClaimed(running, "worker-test");

        assertEquals(RunStatus.SUCCEEDED, completed.status());
        List<RunEvent> retrievalEvents = service.events(legacy, completed.runId()).stream()
            .filter(event -> RunEventTypes.RETRIEVAL_COMPLETED.equals(event.type()))
            .toList();
        assertEquals(1, retrievalEvents.size());
        assertEquals(List.of(citation), service.citations(completed.runId()));
        String eventText = retrievalEvents.get(0).data().toString();
        assertTrue(eventText.contains("Orders.md"));
        assertTrue(eventText.contains("line:10-12"));
        assertFalse(eventText.contains("vector"));
        assertFalse(eventText.contains("embedding"));
    }

    @Test
    void queuedRunsKeepTheirPinnedKnowledgeBindingsAcrossPublishes() {
        configurations.put(1L, AgentRunConfiguration.of(
            1L, "Prompt one", "default", List.of("orders_read"),
            List.of("kb-a"), 5, 0.0, 4_000));
        configurations.put(2L, AgentRunConfiguration.of(
            2L, "Prompt two", "default", List.of("orders_read"),
            List.of("kb-b"), 7, 0.2, 6_000));
        publishedVersions.put("a", 1L);
        String sessionId = sessions.create(ALICE, "pinned-knowledge", null).sessionId();
        RunService service = service();
        AgentRun v1Run = service.start(ALICE, sessionId, "first", "kb-idem-1").run();
        assertEquals(1L, v1Run.agentVersion());

        publishedVersions.put("a", 2L);
        AgentRun v2Run = service.start(ALICE, sessionId, "second", "kb-idem-2").run();
        assertEquals(2L, v2Run.agentVersion());

        service.executeClaimed(
            service.claimForExecution(v1Run.runId(), "worker-1", NOW.plusSeconds(60)),
            "worker-1");
        service.executeClaimed(
            service.claimForExecution(v2Run.runId(), "worker-2", NOW.plusSeconds(60)),
            "worker-2");

        RuntimeRequest first = requests.stream()
            .filter(request -> request.input().equals("first")).findFirst().orElseThrow();
        RuntimeRequest second = requests.stream()
            .filter(request -> request.input().equals("second")).findFirst().orElseThrow();
        assertEquals(Set.of("kb-a"), first.agentConfig().knowledgeBaseIds());
        assertEquals(5, first.agentConfig().knowledgeTopK());
        assertEquals(Set.of("kb-b"), second.agentConfig().knowledgeBaseIds());
        assertEquals(7, second.agentConfig().knowledgeTopK());
        assertEquals(0.2, second.agentConfig().knowledgeMinScore(), 0.0001);
        assertEquals(6_000, second.agentConfig().knowledgeMaxContextChars());
    }

    private static ReadOnlyTool tool(String name) {
        ToolDescriptor descriptor = new ToolDescriptor(
            name, "Read-only " + name, Map.of("type", "object", "properties", Map.of()));
        return new ReadOnlyTool() {
            @Override
            public ToolDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ToolResult invoke(ToolInvocation invocation) {
                return ToolResult.success("ok");
            }
        };
    }

    private record UserRunView(Long agentVersion) {
    }
}
