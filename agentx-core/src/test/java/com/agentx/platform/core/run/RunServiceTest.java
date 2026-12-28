package com.agentx.platform.core.run;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.pricing.ModelCostEstimator;
import com.agentx.platform.core.pricing.ModelPrice;
import com.agentx.platform.core.quota.InMemoryQuotaStore;
import com.agentx.platform.core.quota.RunLimitPolicy;
import com.agentx.platform.core.quota.RunQuotaService;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.ModelUsage;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.InMemorySessionRepository;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T04:00:00Z");
    private static final String WORKER = "worker-test";
    private static final Principal ALICE = principal("alice");
    private static final Principal BOB = principal("bob");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final InMemorySessionRepository sessionRepository = new InMemorySessionRepository();
    private final SessionService sessionService = new SessionService(sessionRepository, clock);
    private final InMemoryRunStore runStore = new InMemoryRunStore();
    private final AgentSession session = sessionService.create(ALICE, "test", null);

    @Test
    void successfulRunPersistsResultAndOrderedEvents() {
        AgentRuntime runtime = request -> Flux.just(
            new RuntimeOutput.TextDelta("hel"),
            new RuntimeOutput.TextDelta("lo")
        );
        RunService service = service(runtime);

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "hello");

        assertEquals(RunStatus.SUCCEEDED, run.status());
        assertEquals("hello", run.reply());
        assertNull(run.error());
        assertNotNull(run.completedAt());
        assertEquals(run.runId(), runStore.findById(run.runId()).orElseThrow().runId());

        List<RunEvent> events = service.events(ALICE, run.runId());
        assertEquals(List.of(
            RunEventTypes.RUN_QUEUED,
            RunEventTypes.RUN_STARTED,
            RunEventTypes.MESSAGE_DELTA,
            RunEventTypes.MESSAGE_DELTA,
            RunEventTypes.RUN_COMPLETED
        ), events.stream().map(RunEvent::type).toList());
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), events.stream().map(RunEvent::sequence).toList());
        assertEquals("hello", events.get(events.size() - 1).text());
    }

    @Test
    void failedRunKeepsPartialReplyAndEmitsFailure() {
        AgentRuntime runtime = request -> Flux.concat(
            Flux.just(new RuntimeOutput.TextDelta("partial")),
            Flux.error(new IllegalStateException("provider down"))
        );
        RunService service = service(runtime);

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "hello");

        assertEquals(RunStatus.FAILED, run.status());
        assertEquals("partial", run.reply());
        assertEquals("Agent runtime failed", run.error());
        assertEquals(RunEventTypes.RUN_FAILED,
            service.events(ALICE, run.runId()).get(service.events(ALICE, run.runId()).size() - 1).type());
    }

    @Test
    void runtimeThatProducesNoTextIsAFailure() {
        RunService service = service(request -> Flux.empty());

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "hello");

        assertEquals(RunStatus.FAILED, run.status());
        assertNull(run.reply());
    }

    @Test
    void runAndItsEventsAreInvisibleToAnotherUser() {
        RunService service = service(request -> Flux.just(new RuntimeOutput.TextDelta("secret")));
        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "hello");

        PlatformException getError = assertThrows(PlatformException.class,
            () -> service.requireOwned(BOB, run.runId()));
        PlatformException eventError = assertThrows(PlatformException.class,
            () -> service.events(BOB, run.runId()));

        assertEquals(PlatformException.Code.NOT_FOUND, getError.code());
        assertEquals(PlatformException.Code.NOT_FOUND, eventError.code());
    }

    @Test
    void listRunsUsesOwnedSessionAndKeysetPagination() {
        RunService service = service(request -> Flux.empty());
        Instant base = NOW;
        storeQueuedRun("run_a", session.sessionId(), base);
        storeRun("run_b", session.sessionId(), base.plusSeconds(1), RunStatus.SUCCEEDED);
        storeRun("run_c", session.sessionId(), base.plusSeconds(2), RunStatus.FAILED);
        AgentSession other = sessionService.create(ALICE, "other", null);
        storeQueuedRun("run_d", other.sessionId(), base.plusSeconds(3));

        RunPage first = service.listRuns(ALICE, session.sessionId(), 2, null);
        assertEquals(List.of("run_c", "run_b"),
            first.items().stream().map(AgentRun::runId).toList());
        assertNotNull(first.nextCursor());
        RunPage second = service.listRuns(ALICE, session.sessionId(), 2, first.nextCursor());
        assertEquals(List.of("run_a"),
            second.items().stream().map(AgentRun::runId).toList());
        assertNull(second.nextCursor());

        storeRun("run_e", session.sessionId(), base.plusSeconds(10), RunStatus.SUCCEEDED);
        RunPage failed = service.listRuns(ALICE, session.sessionId(), 10, null, "failed");
        assertEquals(List.of("run_c"),
            failed.items().stream().map(AgentRun::runId).toList());
        assertNull(failed.nextCursor());
        RunPage succeeded = service.listRuns(ALICE, session.sessionId(), 10, null, "SUCCEEDED");
        assertEquals(List.of("run_e", "run_b"),
            succeeded.items().stream().map(AgentRun::runId).toList());
        RunPage succeededFirst = service.listRuns(
            ALICE, session.sessionId(), 1, null, "succeeded");
        assertEquals(List.of("run_e"),
            succeededFirst.items().stream().map(AgentRun::runId).toList());
        assertNotNull(succeededFirst.nextCursor());
        RunPage succeededSecond = service.listRuns(
            ALICE, session.sessionId(), 1, succeededFirst.nextCursor(), "succeeded");
        assertEquals(List.of("run_b"),
            succeededSecond.items().stream().map(AgentRun::runId).toList());
        assertNull(succeededSecond.nextCursor());
        RunPage recentSucceeded = service.listRuns(
            ALICE, session.sessionId(), 10, null, "succeeded", base.plusSeconds(2));
        assertEquals(List.of("run_e"),
            recentSucceeded.items().stream().map(AgentRun::runId).toList());
        assertNull(recentSucceeded.nextCursor());
        RunPage olderSucceeded = service.listRuns(
            ALICE, session.sessionId(), 10, null, "succeeded",
            null, base.plusSeconds(2));
        assertEquals(List.of("run_b"),
            olderSucceeded.items().stream().map(AgentRun::runId).toList());
        assertNull(olderSucceeded.nextCursor());
        AgentSession bobSession = sessionService.create(BOB, "bob", null);
        runStore.create(new AgentRun(
            "run_bob", bobSession.sessionId(), BOB.tenantId(), BOB.workspaceId(),
            BOB.externalUserId(), BOB.agentId(), "secret", RunStatus.QUEUED,
            null, null, base.plusSeconds(11), null));
        RunPage ownedFirst = service.listOwnedRuns(ALICE, 2, null, null);
        assertEquals(List.of("run_e", "run_d"),
            ownedFirst.items().stream().map(AgentRun::runId).toList());
        assertNotNull(ownedFirst.nextCursor());
        RunPage ownedSecond = service.listOwnedRuns(
            ALICE, 2, ownedFirst.nextCursor(), null);
        assertEquals(List.of("run_c", "run_b"),
            ownedSecond.items().stream().map(AgentRun::runId).toList());
        assertNotNull(ownedSecond.nextCursor());
        RunPage ownedThird = service.listOwnedRuns(
            ALICE, 2, ownedSecond.nextCursor(), null);
        assertEquals(List.of("run_a"),
            ownedThird.items().stream().map(AgentRun::runId).toList());
        assertNull(ownedThird.nextCursor());
        RunPage ownedSucceeded = service.listOwnedRuns(
            ALICE, 10, null, "succeeded", base.plusSeconds(2), base.plusSeconds(20));
        assertEquals(List.of("run_e"),
            ownedSucceeded.items().stream().map(AgentRun::runId).toList());
        RunPage ownedBefore = service.listOwnedRuns(
            ALICE, 10, null, null, null, base.plusSeconds(2));
        assertEquals(List.of("run_b", "run_a"),
            ownedBefore.items().stream().map(AgentRun::runId).toList());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.listOwnedRuns(ALICE, 0, null, null)).code());
        assertThrows(PlatformException.class,
            () -> service.listOwnedRuns(ALICE, 2, "not-a-cursor", null));
        assertEquals(List.of(), service.listRuns(
            ALICE, session.sessionId(), 10, null, null, base.plusSeconds(10))
            .items().stream().map(AgentRun::runId).toList());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.listRuns(ALICE, session.sessionId(), 10, null, "bogus")).code());

        assertEquals(PlatformException.Code.NOT_FOUND,
            assertThrows(PlatformException.class,
                () -> service.listRuns(BOB, session.sessionId(), 2, null)).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.listRuns(ALICE, session.sessionId(), 0, null)).code());
        assertThrows(PlatformException.class,
            () -> service.listRuns(ALICE, session.sessionId(), 2, "not-a-cursor"));
    }

    private void storeQueuedRun(String runId, String sessionId, Instant createdAt) {
        storeRun(runId, sessionId, createdAt, RunStatus.QUEUED);
    }

    private void storeRun(
        String runId,
        String sessionId,
        Instant createdAt,
        RunStatus status
    ) {
        runStore.create(new AgentRun(
            runId, sessionId, ALICE.tenantId(), ALICE.workspaceId(),
            ALICE.externalUserId(), ALICE.agentId(), "hello",
            RunStatus.QUEUED, null, null, createdAt, null));
        if (status == RunStatus.QUEUED) {
            return;
        }
        runStore.markRunning(runId, "test-worker", createdAt, createdAt.plusSeconds(60));
        if (status == RunStatus.SUCCEEDED) {
            runStore.succeed(runId, "test-worker", "ok", createdAt.plusSeconds(1));
        } else if (status == RunStatus.FAILED) {
            runStore.fail(runId, "test-worker", null, "failed", createdAt.plusSeconds(1));
        } else {
            throw new IllegalArgumentException("unsupported test status " + status);
        }
    }

    @Test
    void anotherUserCannotStartRunForForeignSession() {
        RunService service = service(request -> Flux.just(new RuntimeOutput.TextDelta("no")));

        assertThrows(PlatformException.class,
            () -> service.start(BOB, session.sessionId(), "hello", null));
    }

    @Test
    void blankMessageIsRejectedBeforeRuntimeIsInvoked() {
        RunService service = service(request -> {
            throw new AssertionError("must not execute");
        });

        assertThrows(PlatformException.class,
            () -> service.start(ALICE, session.sessionId(), "  ", null));
    }

    @Test
    void storeRejectsInvalidTerminalTransitionsAndDuplicateEvents() {
        AgentRun run = runStore.create(newRun("invalid")).run();
        runStore.markRunning(run.runId(), WORKER, NOW.plusSeconds(1), NOW.plusSeconds(30));

        PlatformException secondStart = assertThrows(PlatformException.class,
            () -> runStore.markRunning(run.runId(), WORKER, NOW.plusSeconds(2), NOW.plusSeconds(31)));
        assertEquals(PlatformException.Code.CONFLICT, secondStart.code());

        runStore.succeed(run.runId(), WORKER, "done", NOW.plusSeconds(3));
        PlatformException secondFinish = assertThrows(PlatformException.class,
            () -> runStore.fail(run.runId(), WORKER, null, "late failure", NOW.plusSeconds(4)));
        assertEquals(PlatformException.Code.CONFLICT, secondFinish.code());
        assertEquals(3, runStore.events(run.runId()).size());
    }

    @Test
    void startQueuesWithoutRunningUntilAWorkerClaims() {
        RunService service = service(request -> Flux.just(new RuntimeOutput.TextDelta("done")));

        RunStartResult started = service.start(ALICE, session.sessionId(), "hello", null);

        assertEquals(RunStatus.QUEUED, started.run().status());
        assertTrue(started.created());
        assertEquals(List.of(RunEventTypes.RUN_QUEUED),
            service.events(ALICE, started.run().runId()).stream().map(RunEvent::type).toList());

        AgentRun running = service.claimForExecution(
            started.run().runId(), WORKER, NOW.plusSeconds(30));
        assertEquals(RunStatus.RUNNING, running.status());
        AgentRun completed = service.executeClaimed(running, WORKER);
        assertEquals(RunStatus.SUCCEEDED, completed.status());
        assertEquals("done", completed.reply());
    }

    @Test
    void idempotencyKeyReturnsExistingRunAndRejectsChangedInput() {
        RunService service = service(request -> Flux.just(new RuntimeOutput.TextDelta("done")));

        RunStartResult first = service.start(ALICE, session.sessionId(), "hello", "retry-1");
        RunStartResult replay = service.start(ALICE, session.sessionId(), "hello", "retry-1");

        assertTrue(first.created());
        assertFalse(replay.created());
        assertEquals(first.run().runId(), replay.run().runId());
        assertEquals(1, runStore.events(first.run().runId()).size());

        PlatformException changed = assertThrows(PlatformException.class,
            () -> service.start(ALICE, session.sessionId(), "different", "retry-1"));
        assertEquals(PlatformException.Code.CONFLICT, changed.code());
    }

    @Test
    void cancellingQueuedRunPreventsClaimAndIsIdempotent() {
        RunService service = service(request -> Flux.just(new RuntimeOutput.TextDelta("no")));
        AgentRun queued = service.start(ALICE, session.sessionId(), "hello", null).run();

        AgentRun cancelled = service.cancel(ALICE, queued.runId());
        AgentRun cancelledAgain = service.cancel(ALICE, queued.runId());

        assertEquals(RunStatus.CANCELLED, cancelled.status());
        assertEquals(RunStatus.CANCELLED, cancelledAgain.status());
        assertNotNull(cancelled.completedAt());
        assertThrows(PlatformException.class,
            () -> service.claimForExecution(queued.runId(), WORKER, NOW.plusSeconds(30)));
        assertEquals(List.of(RunEventTypes.RUN_QUEUED, RunEventTypes.RUN_CANCELLED),
            service.events(ALICE, queued.runId()).stream().map(RunEvent::type).toList());
    }

    @Test
    void runCancelledAfterClaimIsNotHandedToTheRuntime() {
        AtomicBoolean invoked = new AtomicBoolean(false);
        RunService service = service(request -> {
            invoked.set(true);
            return Flux.just(new RuntimeOutput.TextDelta("no"));
        });
        AgentRun queued = service.start(ALICE, session.sessionId(), "hello", null).run();
        AgentRun running = service.claimForExecution(queued.runId(), WORKER, NOW.plusSeconds(30));
        service.cancel(ALICE, queued.runId());

        AgentRun result = service.executeClaimed(running, WORKER);

        assertEquals(RunStatus.CANCELLED, result.status());
        assertFalse(invoked.get());
        assertEquals(List.of(RunEventTypes.RUN_QUEUED, RunEventTypes.RUN_STARTED,
                RunEventTypes.RUN_CANCELLED),
            service.events(ALICE, queued.runId()).stream().map(RunEvent::type).toList());
    }

    @Test
    void eventsAfterReturnsOnlyTheTail() {
        RunService service = service(request -> Flux.just(
            new RuntimeOutput.TextDelta("a"), new RuntimeOutput.TextDelta("b")));
        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "hello");

        List<RunEvent> tail = service.eventsAfter(ALICE, run.runId(), 3);

        assertEquals(List.of(4L, 5L), tail.stream().map(RunEvent::sequence).toList());
        assertEquals(RunEventTypes.MESSAGE_DELTA, tail.get(0).type());
        List<RunEvent> deltas = service.eventsAfter(
            ALICE, run.runId(), 0, RunEventTypes.MESSAGE_DELTA);
        assertEquals(List.of(3L, 4L), deltas.stream().map(RunEvent::sequence).toList());
        assertEquals(List.of(3L), service.eventsAfter(
            ALICE, run.runId(), 0, RunEventTypes.MESSAGE_DELTA, 1).stream()
            .map(RunEvent::sequence).toList());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.eventsAfter(ALICE, run.runId(), 0, null, 0)).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.eventsAfter(ALICE, run.runId(), 0, null, 501)).code());
        assertTrue(service.eventsAfter(
            ALICE, run.runId(), 0, "not.a.real.type").isEmpty());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.eventsAfter(ALICE, run.runId(), 0, "   ")).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.eventsAfter(
                    ALICE, run.runId(), 0, "x".repeat(65))).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST,
            assertThrows(PlatformException.class,
                () -> service.eventsAfter(ALICE, run.runId(), -1)).code());
    }

    @Test
    void toolLifecycleOutputsBecomeEventsWithoutPollutingTheReply() {
        RunService service = service(request -> Flux.just(
            new RuntimeOutput.ToolCallStarted("call_1", "lookup_customer"),
            new RuntimeOutput.ToolCallCompleted("call_1", "lookup_customer"),
            new RuntimeOutput.TextDelta("Found Alice")
        ));

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "who is Alice?");

        assertEquals("Found Alice", run.reply());
        List<RunEvent> events = service.events(ALICE, run.runId());
        assertEquals(List.of(
            RunEventTypes.RUN_QUEUED,
            RunEventTypes.RUN_STARTED,
            RunEventTypes.TOOL_CALL_STARTED,
            RunEventTypes.TOOL_CALL_COMPLETED,
            RunEventTypes.MESSAGE_DELTA,
            RunEventTypes.RUN_COMPLETED
        ), events.stream().map(RunEvent::type).toList());
        RunEvent started = events.get(2);
        assertEquals(Map.of("toolCallId", "call_1", "toolName", "lookup_customer"), started.data());
        assertNull(started.text());
        assertNull(started.error());
    }

    @Test
    void failedToolCallUsesAStablePublicErrorAndRunCanStillComplete() {
        RunService service = service(request -> Flux.just(
            new RuntimeOutput.ToolCallStarted("call_2", "lookup_customer"),
            new RuntimeOutput.ToolCallFailed("call_2", "lookup_customer"),
            new RuntimeOutput.TextDelta("I could not read that customer.")
        ));

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "lookup");

        assertEquals(RunStatus.SUCCEEDED, run.status());
        RunEvent failedTool = service.events(ALICE, run.runId()).stream()
            .filter(event -> RunEventTypes.TOOL_CALL_FAILED.equals(event.type()))
            .findFirst()
            .orElseThrow();
        assertEquals("Tool call failed", failedTool.error());
        assertEquals("lookup_customer", failedTool.data().get("toolName"));
    }

    @Test
    void onlyTheLeaseOwnerCanWriteAndRenew() {
        AgentRun run = runStore.create(newRun("lease")).run();
        runStore.markRunning(run.runId(), "worker-a", NOW.plusSeconds(1), NOW.plusSeconds(10));

        assertFalse(runStore.renewLease(
            run.runId(), "worker-b", NOW.plusSeconds(2), NOW.plusSeconds(20)));
        assertTrue(runStore.renewLease(
            run.runId(), "worker-a", NOW.plusSeconds(2), NOW.plusSeconds(20)));
        PlatformException foreignWrite = assertThrows(PlatformException.class,
            () -> runStore.appendMessageDelta(
                run.runId(), "worker-b", "x", NOW.plusSeconds(3)));
        assertEquals(PlatformException.Code.CONFLICT, foreignWrite.code());

        runStore.appendMessageDelta(run.runId(), "worker-a", "x", NOW.plusSeconds(3));
        runStore.succeed(run.runId(), "worker-a", "done", NOW.plusSeconds(15));
        assertThrows(PlatformException.class,
            () -> runStore.appendMessageDelta(
                run.runId(), "worker-a", "late", NOW.plusSeconds(16)));
    }

    @Test
    void modelUsageIsStoredAsAnEventAndExactBudgetStillSucceeds() {
        ModelUsage usage = new ModelUsage(
            "call_model_1", "qwen-test", 10, 5, 2, 1, 3, 4, 15, 0.25);
        RunService service = service(
            request -> Flux.just(usage, new RuntimeOutput.TextDelta("done")), 15);

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "usage");

        assertEquals(RunStatus.SUCCEEDED, run.status());
        assertEquals("done", run.reply());
        List<RunEvent> events = service.events(ALICE, run.runId());
        assertEquals(List.of(
            RunEventTypes.RUN_QUEUED,
            RunEventTypes.RUN_STARTED,
            RunEventTypes.MODEL_USAGE,
            RunEventTypes.MESSAGE_DELTA,
            RunEventTypes.RUN_COMPLETED
        ), events.stream().map(RunEvent::type).toList());
        RunEvent usageEvent = events.get(2);
        assertEquals("call_model_1", usageEvent.data().get("modelCallId"));
        assertEquals("qwen-test", usageEvent.data().get("modelName"));
        assertEquals(10L, usageEvent.data().get("inputTokens"));
        assertEquals(5L, usageEvent.data().get("outputTokens"));
        assertEquals(15L, usageEvent.data().get("totalTokens"));
        assertEquals(0.25, usageEvent.data().get("timeSeconds"));
        assertNull(usageEvent.text());
        assertNull(usageEvent.error());
    }

    @Test
    void cumulativeUsageOverBudgetFailsTheRunAndKeepsRecordedUsage() {
        RunService service = service(request -> Flux.just(
            new ModelUsage("call_1", "qwen-test", 12, 8, 0, 0, 0, 0, 20, 0.1),
            new RuntimeOutput.TextDelta("partial "),
            new ModelUsage("call_2", "qwen-test", 10, 5, 0, 0, 0, 0, 15, 0.1),
            new RuntimeOutput.TextDelta("should-not-arrive")
        ), 30);

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "budget");

        assertEquals(RunStatus.FAILED, run.status());
        assertEquals("Run token budget exceeded", run.error());
        assertEquals("partial ", run.reply());
        List<RunEvent> events = service.events(ALICE, run.runId());
        assertEquals(2, events.stream()
            .filter(event -> RunEventTypes.MODEL_USAGE.equals(event.type())).count());
        assertEquals(RunEventTypes.RUN_FAILED, events.get(events.size() - 1).type());
        assertNotNull(run.completedAt());
    }

    @Test
    void runStartRateLimitCountsNewStartsButIdempotentReplayReturnsTheExistingRun() {
        RunQuotaService quotas = new RunQuotaService(
            new InMemoryQuotaStore(),
            new RunLimitPolicy(1, Duration.ofMinutes(1), 0, Duration.ofHours(24)),
            clock
        );
        RunService service = service(
            request -> Flux.just(new RuntimeOutput.TextDelta("ok")), quotas);

        RunStartResult first = service.start(ALICE, session.sessionId(), "hello", "limit-key");
        assertTrue(first.created());
        RunStartResult replay = service.start(ALICE, session.sessionId(), "hello", "limit-key");
        assertFalse(replay.created());
        assertEquals(first.run().runId(), replay.run().runId());

        PlatformException limited = assertThrows(PlatformException.class,
            () -> service.start(ALICE, session.sessionId(), "second", "limit-key-2"));
        assertEquals(PlatformException.Code.TOO_MANY_REQUESTS, limited.code());
        assertEquals("Run rate limit exceeded", limited.getMessage());
        assertFalse(service.start(ALICE, session.sessionId(), "hello", "limit-key").created());
    }

    @Test
    void tokenQuotaExceededFailsTheRunAfterRecordingUsageAndBlocksFurtherStarts() {
        InMemoryQuotaStore quotaStore = new InMemoryQuotaStore();
        RunQuotaService quotas = new RunQuotaService(
            quotaStore,
            new RunLimitPolicy(0, Duration.ofMinutes(1), 25, Duration.ofHours(24)),
            clock
        );
        RunService service = service(request -> Flux.just(
            new ModelUsage("call_1", "qwen-test", 20, 0, 0, 0, 0, 0, 20, 0.1),
            new RuntimeOutput.TextDelta("partial "),
            new ModelUsage("call_2", "qwen-test", 10, 0, 0, 0, 0, 0, 10, 0.1),
            new RuntimeOutput.TextDelta("late")
        ), quotas);

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "token-quota");

        assertEquals(RunStatus.FAILED, run.status());
        assertEquals("Run token quota exceeded", run.error());
        assertEquals("partial ", run.reply());
        assertEquals(2, service.events(ALICE, run.runId()).stream()
            .filter(event -> RunEventTypes.MODEL_USAGE.equals(event.type())).count());

        PlatformException exhausted = assertThrows(PlatformException.class,
            () -> service.start(ALICE, session.sessionId(), "again", "token-quota-2"));
        assertEquals(PlatformException.Code.TOO_MANY_REQUESTS, exhausted.code());
        assertEquals("Run token quota exceeded", exhausted.getMessage());
    }

    @Test
    void pricedModelUsageEmitsAnEstimatedCostEventUsingTheConfiguredPriceTable() {
        ModelPrice price = new ModelPrice(
            "qwen-test", new BigDecimal("0.8"), new BigDecimal("2.0"));
        ModelCostEstimator estimator = new ModelCostEstimator(
            name -> "qwen-test".equals(name) ? Optional.of(price) : Optional.empty(), "USD");
        ModelUsage usage = new ModelUsage(
            "call_cost", "qwen-test", 1_000, 500, 0, 0, 0, 0, 1_500, 0.1);
        RunService service = service(
            request -> Flux.just(usage, new RuntimeOutput.TextDelta("done")), estimator);

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "cost");

        assertEquals(RunStatus.SUCCEEDED, run.status());
        List<RunEvent> events = service.events(ALICE, run.runId());
        assertEquals(List.of(
            RunEventTypes.RUN_QUEUED,
            RunEventTypes.RUN_STARTED,
            RunEventTypes.MODEL_USAGE,
            RunEventTypes.MODEL_COST,
            RunEventTypes.MESSAGE_DELTA,
            RunEventTypes.RUN_COMPLETED
        ), events.stream().map(RunEvent::type).toList());
        RunEvent cost = events.get(3);
        assertEquals("call_cost", cost.data().get("modelCallId"));
        assertEquals("qwen-test", cost.data().get("modelName"));
        assertEquals("USD", cost.data().get("currency"));
        assertEquals(1_000L, ((Number) cost.data().get("inputTokens")).longValue());
        assertEquals(500L, ((Number) cost.data().get("outputTokens")).longValue());
        assertEquals(new BigDecimal("0.000800000000"), cost.data().get("inputCost"));
        assertEquals(new BigDecimal("0.001000000000"), cost.data().get("outputCost"));
        assertEquals(new BigDecimal("0.001800000000"), cost.data().get("totalCost"));
        assertNull(cost.text());
        assertNull(cost.error());
    }

    @Test
    void unpricedModelUsageDoesNotEmitACostEvent() {
        ModelCostEstimator estimator = new ModelCostEstimator(name -> Optional.empty(), "USD");
        RunService service = service(
            request -> Flux.just(
                new ModelUsage("call_unpriced", "other-model", 10, 5, 0, 0, 0, 0, 15, 0.1),
                new RuntimeOutput.TextDelta("done")),
            estimator);

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "no price");

        assertEquals(RunStatus.SUCCEEDED, run.status());
        assertEquals(0, service.events(ALICE, run.runId()).stream()
            .filter(event -> RunEventTypes.MODEL_COST.equals(event.type())).count());
    }

    @Test
    void costQuotaExceededFailsTheRunAfterRecordingBothCostEventsAndBlocksFurtherStarts() {
        InMemoryQuotaStore quotaStore = new InMemoryQuotaStore();
        RunQuotaService quotas = new RunQuotaService(
            quotaStore,
            new RunLimitPolicy(
                0, Duration.ofMinutes(1), 0, Duration.ofHours(24),
                new BigDecimal("0.002"), Duration.ofHours(24)),
            clock,
            "USD"
        );
        ModelPrice price = new ModelPrice(
            "qwen-test", new BigDecimal("0.8"), new BigDecimal("2.0"));
        ModelCostEstimator estimator = new ModelCostEstimator(
            name -> "qwen-test".equals(name) ? Optional.of(price) : Optional.empty(), "USD");
        AgentRuntime runtime = request -> Flux.just(
            new ModelUsage("call_1", "qwen-test", 1_000, 500, 0, 0, 0, 0, 1_500, 0.1),
            new RuntimeOutput.TextDelta("partial "),
            new ModelUsage("call_2", "qwen-test", 1_000, 500, 0, 0, 0, 0, 1_500, 0.1),
            new RuntimeOutput.TextDelta("late")
        );
        RunService service = new RunService(
            sessionService,
            runStore,
            runtime,
            clock,
            Duration.ofSeconds(5),
            ConversationHistoryPolicy.defaults(),
            0,
            Duration.ofMillis(250),
            quotas,
            estimator
        );

        AgentRun run = startAndRun(service, ALICE, session.sessionId(), "cost quota");

        assertEquals(RunStatus.FAILED, run.status());
        assertEquals("Run cost quota exceeded", run.error());
        assertEquals("partial ", run.reply());
        List<RunEvent> events = service.events(ALICE, run.runId());
        assertEquals(List.of(
            RunEventTypes.RUN_QUEUED,
            RunEventTypes.RUN_STARTED,
            RunEventTypes.MODEL_USAGE,
            RunEventTypes.MODEL_COST,
            RunEventTypes.MESSAGE_DELTA,
            RunEventTypes.MODEL_USAGE,
            RunEventTypes.MODEL_COST,
            RunEventTypes.RUN_FAILED
        ), events.stream().map(RunEvent::type).toList());

        PlatformException blocked = assertThrows(PlatformException.class,
            () -> service.start(ALICE, session.sessionId(), "again", "cost-quota-2"));
        assertEquals(PlatformException.Code.TOO_MANY_REQUESTS, blocked.code());
        assertEquals("Run cost quota exceeded", blocked.getMessage());
    }

    @Test
    void expiredLeaseBlocksWritesAndReaperFailsRunWithoutRetrying() {
        RunService service = service(request -> Flux.just(new RuntimeOutput.TextDelta("never")));
        AgentRun queued = service.start(ALICE, session.sessionId(), "hello", null).run();
        service.claimForExecution(queued.runId(), WORKER, NOW.plusSeconds(5));

        assertThrows(PlatformException.class,
            () -> runStore.appendMessageDelta(
                queued.runId(), WORKER, "late", NOW.plusSeconds(6)));
        assertEquals(1, runStore.failExpiredRuns(NOW.plusSeconds(6), 10));

        AgentRun failed = runStore.findById(queued.runId()).orElseThrow();
        assertEquals(RunStatus.FAILED, failed.status());
        assertEquals(RunStore.LEASE_EXPIRED_ERROR, failed.error());
        assertEquals(List.of(RunEventTypes.RUN_QUEUED, RunEventTypes.RUN_STARTED,
                RunEventTypes.RUN_FAILED),
            runStore.events(queued.runId()).stream().map(RunEvent::type).toList());
        assertEquals(0, runStore.failExpiredRuns(NOW.plusSeconds(7), 10));
    }

    @Test
    void runCapturesTheVerifiedPrincipalRolesAndPassesThemToTheRuntime() {
        AtomicReference<RuntimeRequest> seen = new AtomicReference<>();
        AgentRuntime runtime = request -> {
            seen.set(request);
            return Flux.just(new RuntimeOutput.TextDelta("ok"));
        };
        Principal actor = new Principal(
            "tenant-a", "workspace-1", "alice", "agent-1", "embed",
            Instant.parse("2026-12-23T05:00:00Z"), Set.of("finance", "approver"));
        RunService service = service(runtime);

        AgentRun queued = service.start(actor, session.sessionId(), "hello", null).run();
        assertEquals(Set.of("finance", "approver"), queued.roles());
        AgentRun running = service.claimForExecution(
            queued.runId(), WORKER, NOW.plusSeconds(30));
        service.executeClaimed(running, WORKER);

        assertEquals(Set.of("finance", "approver"), seen.get().roles());
        assertEquals(Set.of("finance", "approver"),
            runStore.findById(queued.runId()).orElseThrow().roles());
    }

    private AgentRun startAndRun(RunService service, Principal principal, String sessionId, String message) {
        AgentRun queued = service.start(principal, sessionId, message, null).run();
        AgentRun running = service.claimForExecution(queued.runId(), WORKER, NOW.plusSeconds(30));
        return service.executeClaimed(running, WORKER);
    }

    private AgentRun newRun(String input) {
        return new AgentRun(
            "run_manual", session.sessionId(), ALICE.tenantId(), ALICE.workspaceId(),
            ALICE.externalUserId(), ALICE.agentId(), input, RunStatus.QUEUED,
            null, null, NOW, null
        );
    }

    private RunService service(AgentRuntime runtime) {
        return new RunService(sessionService, runStore, runtime, clock, Duration.ofSeconds(5));
    }

    private RunService service(AgentRuntime runtime, long maxTotalTokens) {
        return new RunService(
            sessionService,
            runStore,
            runtime,
            clock,
            Duration.ofSeconds(5),
            ConversationHistoryPolicy.defaults(),
            maxTotalTokens
        );
    }

    private RunService service(AgentRuntime runtime, RunQuotaService quotas) {
        return new RunService(
            sessionService,
            runStore,
            runtime,
            clock,
            Duration.ofSeconds(5),
            ConversationHistoryPolicy.defaults(),
            0,
            Duration.ofMillis(250),
            quotas
        );
    }

    private RunService service(AgentRuntime runtime, ModelCostEstimator estimator) {
        return new RunService(
            sessionService,
            runStore,
            runtime,
            clock,
            Duration.ofSeconds(5),
            ConversationHistoryPolicy.defaults(),
            0,
            Duration.ofMillis(250),
            null,
            estimator
        );
    }

    private static Principal principal(String user) {
        return new Principal("tenant-a", "workspace-1", user, "agent-1", "embed",
            Instant.parse("2026-12-23T05:00:00Z"));
    }
}
