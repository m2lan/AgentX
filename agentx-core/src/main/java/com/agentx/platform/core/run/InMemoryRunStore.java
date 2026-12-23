package com.agentx.platform.core.run;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Thread-safe in-memory adapter used by core tests. Production wiring uses the
 * JDBC adapter so state and events survive a process restart.
 */
public final class InMemoryRunStore implements RunStore {

    private final Map<String, AgentRun> runs = new HashMap<>();
    private final Map<String, List<RunEvent>> events = new HashMap<>();

    @Override
    public synchronized AgentRun create(AgentRun queuedRun) {
        if (queuedRun.status() != RunStatus.QUEUED) {
            throw PlatformException.invalid("A new run must be queued");
        }
        if (runs.putIfAbsent(queuedRun.runId(), queuedRun) != null) {
            throw new PlatformException(PlatformException.Code.CONFLICT, "Run already exists");
        }
        events.put(queuedRun.runId(), new ArrayList<>());
        appendEvent(queuedRun.runId(), RunEventTypes.RUN_QUEUED, queuedRun.createdAt(), null, null);
        return queuedRun;
    }

    @Override
    public synchronized AgentRun markRunning(String runId, Instant startedAt) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.QUEUED, "Run can only start from queued");
        AgentRun running = run.withStatus(RunStatus.RUNNING, null, null, null);
        runs.put(runId, running);
        appendEvent(runId, RunEventTypes.RUN_STARTED, startedAt, null, null);
        return running;
    }

    @Override
    public synchronized void appendMessageDelta(String runId, String text, Instant occurredAt) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.RUNNING, "Message deltas are only accepted while running");
        appendEvent(runId, RunEventTypes.MESSAGE_DELTA, occurredAt, text, null);
    }

    @Override
    public synchronized AgentRun succeed(String runId, String reply, Instant completedAt) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.RUNNING, "Run can only succeed from running");
        AgentRun succeeded = run.withStatus(RunStatus.SUCCEEDED, reply, null, completedAt);
        runs.put(runId, succeeded);
        appendEvent(runId, RunEventTypes.RUN_COMPLETED, completedAt, reply, null);
        return succeeded;
    }

    @Override
    public synchronized AgentRun fail(String runId, String reply, String error, Instant completedAt) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.RUNNING, "Run can only fail from running");
        AgentRun failed = run.withStatus(RunStatus.FAILED, reply, error, completedAt);
        runs.put(runId, failed);
        appendEvent(runId, RunEventTypes.RUN_FAILED, completedAt, null, error);
        return failed;
    }

    @Override
    public synchronized Optional<AgentRun> findById(String runId) {
        return Optional.ofNullable(runs.get(runId));
    }

    @Override
    public synchronized List<RunEvent> events(String runId) {
        List<RunEvent> runEvents = events.get(runId);
        return runEvents == null ? List.of() : List.copyOf(runEvents);
    }

    private void appendEvent(String runId, String type, Instant occurredAt, String text, String error) {
        List<RunEvent> runEvents = events.get(runId);
        long sequence = runEvents.size() + 1L;
        runEvents.add(new RunEvent(runId, sequence, type, occurredAt, text, error));
    }

    private AgentRun require(String runId) {
        return Optional.ofNullable(runs.get(runId))
            .orElseThrow(() -> PlatformException.notFound("Run not found"));
    }

    private static void ensureStatus(AgentRun run, RunStatus expected, String message) {
        if (run.status() != expected) {
            throw new PlatformException(PlatformException.Code.CONFLICT, message);
        }
    }
}
