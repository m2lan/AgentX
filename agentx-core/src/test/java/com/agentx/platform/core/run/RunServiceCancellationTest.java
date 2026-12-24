package com.agentx.platform.core.run;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.InMemorySessionRepository;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEventTypes;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunServiceCancellationTest {

    private static final Principal ALICE = new Principal(
        "tenant-a", "workspace-1", "alice", "agent-1", "embed",
        Instant.now().plusSeconds(3600));

    @Test
    void cancellingARunStopsAHungModelCallWithoutWaitingForRuntimeTimeout() throws Exception {
        Clock clock = Clock.systemUTC();
        InMemorySessionRepository sessionsRepo = new InMemorySessionRepository();
        SessionService sessions = new SessionService(sessionsRepo, clock);
        InMemoryRunStore store = new InMemoryRunStore();
        AtomicBoolean upstreamCancelled = new AtomicBoolean();
        AtomicInteger interrupts = new AtomicInteger();
        AgentRuntime hungRuntime = new AgentRuntime() {
            @Override
            public Flux<RuntimeOutput> stream(com.agentx.platform.core.runtime.RuntimeRequest request) {
                return Flux.<RuntimeOutput>never().doOnCancel(() -> upstreamCancelled.set(true));
            }

            @Override
            public void interrupt(String runId) {
                interrupts.incrementAndGet();
            }
        };
        RunService service = new RunService(
            sessions, store, hungRuntime, clock, Duration.ofSeconds(30),
            ConversationHistoryPolicy.defaults(), 0, Duration.ofMillis(30));
        AgentSession session = sessions.create(ALICE, "cancel", null);
        AgentRun queued = service.start(ALICE, session.sessionId(), "long task", null).run();
        AgentRun running = service.claimForExecution(
            queued.runId(), "worker-1", clock.instant().plusSeconds(60));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<AgentRun> execution = executor.submit(() -> service.executeClaimed(running, "worker-1"));
            Thread.sleep(120);
            assertFalse(execution.isDone(), "hung runtime must still be running before cancel");

            service.cancel(ALICE, running.runId());
            AgentRun result = execution.get(2, TimeUnit.SECONDS);

            assertEquals(RunStatus.CANCELLED, result.status());
            assertTrue(upstreamCancelled.get(), "subscription to runtime Flux must be cancelled");
            assertTrue(interrupts.get() >= 1, "runtime interrupt hook should be invoked");
            List<String> eventTypes = store.events(running.runId()).stream().map(e -> e.type()).toList();
            assertTrue(eventTypes.contains(RunEventTypes.RUN_CANCELLED));
            assertFalse(eventTypes.contains(RunEventTypes.RUN_FAILED));
            assertFalse(eventTypes.contains(RunEventTypes.RUN_COMPLETED));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void leaseExpiryReapingAlsoUnblocksAHungRuntime() throws Exception {
        Clock clock = Clock.systemUTC();
        InMemorySessionRepository sessionsRepo = new InMemorySessionRepository();
        SessionService sessions = new SessionService(sessionsRepo, clock);
        InMemoryRunStore store = new InMemoryRunStore();
        AtomicBoolean upstreamCancelled = new AtomicBoolean();
        AgentRuntime hungRuntime = request -> Flux.<RuntimeOutput>never()
            .doOnCancel(() -> upstreamCancelled.set(true));
        RunService service = new RunService(
            sessions, store, hungRuntime, clock, Duration.ofSeconds(30),
            ConversationHistoryPolicy.defaults(), 0, Duration.ofMillis(30));
        AgentSession session = sessions.create(ALICE, "lease-expiry", null);
        AgentRun queued = service.start(ALICE, session.sessionId(), "long task", null).run();
        Instant now = clock.instant();
        AgentRun running = service.claimForExecution(queued.runId(), "worker-1", now.plusMillis(120));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<AgentRun> execution = executor.submit(() -> service.executeClaimed(running, "worker-1"));
            Thread.sleep(150);
            service.failExpiredRuns(clock.instant(), 10);
            AgentRun result = execution.get(2, TimeUnit.SECONDS);

            assertEquals(RunStatus.FAILED, result.status());
            assertEquals(RunStore.LEASE_EXPIRED_ERROR, result.error());
            assertTrue(upstreamCancelled.get());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void runtimeTimeoutStillFailsHungRunWhenNoCancelArrives() {
        Clock clock = Clock.systemUTC();
        InMemorySessionRepository sessionsRepo = new InMemorySessionRepository();
        SessionService sessions = new SessionService(sessionsRepo, clock);
        InMemoryRunStore store = new InMemoryRunStore();
        AtomicBoolean upstreamCancelled = new AtomicBoolean();
        AgentRuntime hungRuntime = request -> Flux.<RuntimeOutput>never()
            .doOnCancel(() -> upstreamCancelled.set(true));
        RunService service = new RunService(
            sessions, store, hungRuntime, clock, Duration.ofMillis(150),
            ConversationHistoryPolicy.defaults(), 0, Duration.ofMillis(30));
        AgentSession session = sessions.create(ALICE, "timeout", null);
        AgentRun queued = service.start(ALICE, session.sessionId(), "timeout", null).run();
        AgentRun running = service.claimForExecution(
            queued.runId(), "worker-1", clock.instant().plusSeconds(60));

        AgentRun result = service.executeClaimed(running, "worker-1");

        assertEquals(RunStatus.FAILED, result.status());
        assertEquals("Agent runtime failed", result.error());
        assertTrue(upstreamCancelled.get(), "timeout must cancel the upstream runtime Flux");
    }

    @Test
    void cancelCheckIntervalMustBePositive() {
        InMemorySessionRepository sessionsRepo = new InMemorySessionRepository();
        Clock clock = Clock.systemUTC();
        assertThrows(IllegalArgumentException.class, () -> new RunService(
            new SessionService(sessionsRepo, clock), new InMemoryRunStore(),
            request -> Flux.empty(), clock, Duration.ofSeconds(5),
            ConversationHistoryPolicy.defaults(), 0, Duration.ZERO));
    }
}
