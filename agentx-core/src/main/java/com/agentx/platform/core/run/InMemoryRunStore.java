package com.agentx.platform.core.run;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.pricing.ModelCost;
import com.agentx.platform.core.runtime.ModelUsage;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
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
    private final Map<String, String> idempotencyRuns = new HashMap<>();
    private final Map<String, String> leaseOwners = new HashMap<>();
    private final Map<String, Instant> leaseExpirations = new HashMap<>();

    @Override
    public synchronized RunCreation create(AgentRun queuedRun, String idempotencyKey) {
        if (queuedRun.status() != RunStatus.QUEUED) {
            throw PlatformException.invalid("A new run must be queued");
        }
        if (idempotencyKey != null) {
            String existingId = idempotencyRuns.get(key(queuedRun.sessionId(), idempotencyKey));
            if (existingId != null) {
                return new RunCreation(runs.get(existingId), false);
            }
        }
        if (runs.putIfAbsent(queuedRun.runId(), queuedRun) != null) {
            throw new PlatformException(PlatformException.Code.CONFLICT, "Run already exists");
        }
        events.put(queuedRun.runId(), new ArrayList<>());
        appendEvent(queuedRun.runId(), RunEventTypes.RUN_QUEUED, queuedRun.createdAt(), null, null);
        if (idempotencyKey != null) {
            idempotencyRuns.put(key(queuedRun.sessionId(), idempotencyKey), queuedRun.runId());
        }
        return new RunCreation(queuedRun, true);
    }

    @Override
    public synchronized Optional<AgentRun> findByIdempotencyKey(
        String sessionId,
        String idempotencyKey
    ) {
        if (sessionId == null || idempotencyKey == null) {
            return Optional.empty();
        }
        String runId = idempotencyRuns.get(key(sessionId, idempotencyKey));
        return runId == null ? Optional.empty() : Optional.ofNullable(runs.get(runId));
    }

    @Override
    public synchronized AgentRun markRunning(
        String runId,
        String workerId,
        Instant startedAt,
        Instant leaseExpiresAt
    ) {
        if (workerId == null || workerId.isBlank() || !leaseExpiresAt.isAfter(startedAt)) {
            throw PlatformException.invalid("A running run requires an owner and a future lease");
        }
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.QUEUED, "Run can only start from queued");
        AgentRun running = run.withStatus(RunStatus.RUNNING, null, null, null);
        runs.put(runId, running);
        leaseOwners.put(runId, workerId);
        leaseExpirations.put(runId, leaseExpiresAt);
        appendEvent(runId, RunEventTypes.RUN_STARTED, startedAt, null, null);
        return running;
    }

    @Override
    public synchronized boolean renewLease(
        String runId,
        String workerId,
        Instant now,
        Instant newLeaseExpiresAt
    ) {
        AgentRun run = runs.get(runId);
        if (run == null || run.status() != RunStatus.RUNNING
            || !workerId.equals(leaseOwners.get(runId))
            || leaseExpirations.get(runId) == null
            || !leaseExpirations.get(runId).isAfter(now)) {
            return false;
        }
        leaseExpirations.put(runId, newLeaseExpiresAt);
        return true;
    }

    @Override
    public synchronized void appendMessageDelta(
        String runId,
        String workerId,
        String text,
        Instant occurredAt
    ) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.RUNNING, "Message deltas are only accepted while running");
        requireLease(runId, workerId, occurredAt);
        appendEvent(runId, RunEventTypes.MESSAGE_DELTA, occurredAt, text, null);
    }

    @Override
    public synchronized void appendToolEvent(
        String runId,
        String workerId,
        String eventType,
        String toolCallId,
        String toolName,
        String error,
        Instant occurredAt
    ) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.RUNNING, "Tool events are only accepted while running");
        requireLease(runId, workerId, occurredAt);
        if (!RunEventTypes.TOOL_CALL_STARTED.equals(eventType)
            && !RunEventTypes.TOOL_CALL_COMPLETED.equals(eventType)
            && !RunEventTypes.TOOL_CALL_FAILED.equals(eventType)) {
            throw PlatformException.invalid("Unsupported tool event type");
        }
        if (toolCallId == null || toolCallId.isBlank()
            || toolName == null || toolName.isBlank()) {
            throw PlatformException.invalid("Tool event requires a call id and tool name");
        }
        Map<String, Object> data = new HashMap<>();
        data.put("toolCallId", toolCallId);
        data.put("toolName", toolName);
        appendEvent(runId, eventType, occurredAt, null, error, data);
    }

    @Override
    public synchronized void appendModelUsage(
        String runId,
        String workerId,
        ModelUsage usage,
        Instant occurredAt
    ) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.RUNNING, "Model usage is only accepted while running");
        requireLease(runId, workerId, occurredAt);
        appendEvent(runId, RunEventTypes.MODEL_USAGE, occurredAt, null, null, usage.toEventData());
    }

    @Override
    public synchronized void appendModelCost(
        String runId,
        String workerId,
        ModelCost cost,
        Instant occurredAt
    ) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.RUNNING, "Model cost is only accepted while running");
        requireLease(runId, workerId, occurredAt);
        appendEvent(runId, RunEventTypes.MODEL_COST, occurredAt, null, null, cost.toEventData());
    }

    @Override
    public synchronized void appendRetrievalCompleted(
        String runId,
        String workerId,
        String toolCallId,
        List<RetrievalCitation> citations,
        Instant occurredAt
    ) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.RUNNING,
            "Retrieval events are only accepted while running");
        requireLease(runId, workerId, occurredAt);
        if (toolCallId == null || toolCallId.isBlank()) {
            throw PlatformException.invalid(
                "Retrieval event requires a tool call id");
        }
        Map<String, Object> data = new HashMap<>();
        data.put("toolCallId", toolCallId);
        data.put("citations", citations == null ? List.of()
            : citations.stream().map(RetrievalCitation::toEventData).toList());
        appendEvent(runId, RunEventTypes.RETRIEVAL_COMPLETED,
            occurredAt, null, null, data);
    }

    @Override
    public synchronized AgentRun succeed(
        String runId,
        String workerId,
        String reply,
        Instant completedAt
    ) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.RUNNING, "Run can only succeed from running");
        requireLease(runId, workerId, completedAt);
        AgentRun succeeded = run.withStatus(RunStatus.SUCCEEDED, reply, null, completedAt);
        runs.put(runId, succeeded);
        clearLease(runId);
        appendEvent(runId, RunEventTypes.RUN_COMPLETED, completedAt, reply, null);
        return succeeded;
    }

    @Override
    public synchronized AgentRun fail(
        String runId,
        String workerId,
        String reply,
        String error,
        Instant completedAt
    ) {
        AgentRun run = require(runId);
        ensureStatus(run, RunStatus.RUNNING, "Run can only fail from running");
        requireLease(runId, workerId, completedAt);
        AgentRun failed = run.withStatus(RunStatus.FAILED, reply, error, completedAt);
        runs.put(runId, failed);
        clearLease(runId);
        appendEvent(runId, RunEventTypes.RUN_FAILED, completedAt, null, error);
        return failed;
    }

    @Override
    public synchronized int failExpiredRuns(Instant now, int limit) {
        if (limit < 1) {
            return 0;
        }
        List<AgentRun> expired = runs.values().stream()
            .filter(run -> run.status() == RunStatus.RUNNING)
            .filter(run -> {
                Instant expiresAt = leaseExpirations.get(run.runId());
                return expiresAt == null || !expiresAt.isAfter(now);
            })
            .sorted((left, right) -> left.createdAt().compareTo(right.createdAt()))
            .limit(limit)
            .toList();
        int failedCount = 0;
        for (AgentRun run : expired) {
            AgentRun failed = run.withStatus(
                RunStatus.FAILED, run.reply(), RunStore.LEASE_EXPIRED_ERROR, now);
            runs.put(run.runId(), failed);
            clearLease(run.runId());
            appendEvent(run.runId(), RunEventTypes.RUN_FAILED, now, null, RunStore.LEASE_EXPIRED_ERROR);
            failedCount++;
        }
        return failedCount;
    }

    @Override
    public synchronized AgentRun cancel(String runId, Instant cancelledAt) {
        AgentRun run = require(runId);
        if (run.status() == RunStatus.CANCELLED) {
            return run;
        }
        if (run.status().isTerminal()) {
            throw new PlatformException(PlatformException.Code.CONFLICT, "Run is already terminal");
        }
        AgentRun cancelled = run.withStatus(RunStatus.CANCELLED, run.reply(), null, cancelledAt);
        runs.put(runId, cancelled);
        clearLease(runId);
        appendEvent(runId, RunEventTypes.RUN_CANCELLED, cancelledAt, null, null);
        return cancelled;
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

    @Override
    public synchronized List<RunEvent> eventsAfter(String runId, long afterSequence) {
        if (afterSequence < 0) {
            throw PlatformException.invalid("afterSequence must not be negative");
        }
        List<RunEvent> runEvents = events.get(runId);
        if (runEvents == null) {
            return List.of();
        }
        return runEvents.stream()
            .filter(event -> event.sequence() > afterSequence)
            .toList();
    }

    @Override
    public synchronized List<String> findQueuedRunIds(int limit) {
        if (limit < 1) {
            return List.of();
        }
        return runs.values().stream()
            .filter(run -> run.status() == RunStatus.QUEUED)
            .sorted((left, right) -> left.createdAt().compareTo(right.createdAt()))
            .limit(limit)
            .map(AgentRun::runId)
            .toList();
    }

    @Override
    public synchronized List<AgentRun> recentSucceededRuns(
        String sessionId,
        String excludeRunId,
        Instant completedBefore,
        int limit
    ) {
        if (limit < 1) {
            return List.of();
        }
        return runs.values().stream()
            .filter(run -> run.sessionId().equals(sessionId))
            .filter(run -> !run.runId().equals(excludeRunId))
            .filter(run -> run.status() == RunStatus.SUCCEEDED && run.reply() != null)
            .filter(run -> run.completedAt() != null && run.completedAt().isBefore(completedBefore))
            .sorted(Comparator.comparing(AgentRun::createdAt)
                .thenComparing(AgentRun::completedAt)
                .thenComparing(AgentRun::runId)
                .reversed())
            .limit(Math.min(limit, 1_000))
            .toList();
    }

    @Override
    public synchronized List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit
    ) {
        return listBySession(sessionId, beforeCreatedAt, beforeRunId, limit, null);
    }

    @Override
    public synchronized List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit,
        RunStatus status
    ) {
        return listBySession(
            sessionId, beforeCreatedAt, beforeRunId, limit, status, null);
    }

    @Override
    public synchronized List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit,
        RunStatus status,
        Instant createdAfter
    ) {
        return listBySession(
            sessionId, beforeCreatedAt, beforeRunId, limit, status,
            createdAfter, null);
    }

    @Override
    public synchronized List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit,
        RunStatus status,
        Instant createdAfter,
        Instant createdBefore
    ) {
        if (limit < 1) {
            return List.of();
        }
        return runs.values().stream()
            .filter(run -> run.sessionId().equals(sessionId))
            .filter(run -> status == null || run.status() == status)
            .filter(run -> createdAfter == null
                || run.createdAt().isAfter(createdAfter))
            .filter(run -> createdBefore == null
                || run.createdAt().isBefore(createdBefore))
            .filter(run -> beforeCreatedAt == null
                || run.createdAt().isBefore(beforeCreatedAt)
                || (run.createdAt().equals(beforeCreatedAt)
                    && run.runId().compareTo(beforeRunId) < 0))
            .sorted(Comparator.comparing(AgentRun::createdAt)
                .thenComparing(AgentRun::runId).reversed())
            .limit(limit)
            .toList();
    }

    @Override
    public synchronized List<AgentRun> listOwned(
        String tenantId,
        String workspaceId,
        String externalUserId,
        String agentId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit,
        RunStatus status,
        Instant createdAfter,
        Instant createdBefore
    ) {
        if (limit < 1) {
            return List.of();
        }
        return runs.values().stream()
            .filter(run -> run.tenantId().equals(tenantId)
                && run.workspaceId().equals(workspaceId)
                && run.externalUserId().equals(externalUserId)
                && run.agentId().equals(agentId))
            .filter(run -> status == null || run.status() == status)
            .filter(run -> createdAfter == null
                || run.createdAt().isAfter(createdAfter))
            .filter(run -> createdBefore == null
                || run.createdAt().isBefore(createdBefore))
            .filter(run -> beforeCreatedAt == null
                || run.createdAt().isBefore(beforeCreatedAt)
                || (run.createdAt().equals(beforeCreatedAt)
                    && run.runId().compareTo(beforeRunId) < 0))
            .sorted(Comparator.comparing(AgentRun::createdAt)
                .thenComparing(AgentRun::runId).reversed())
            .limit(limit)
            .toList();
    }

    private void appendEvent(String runId, String type, Instant occurredAt, String text, String error) {
        appendEvent(runId, type, occurredAt, text, error, null);
    }

    private void appendEvent(
        String runId,
        String type,
        Instant occurredAt,
        String text,
        String error,
        Map<String, Object> data
    ) {
        List<RunEvent> runEvents = events.get(runId);
        long sequence = runEvents.size() + 1L;
        runEvents.add(new RunEvent(runId, sequence, type, occurredAt, text, error, data));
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

    private void requireLease(String runId, String workerId, Instant at) {
        Instant expiresAt = leaseExpirations.get(runId);
        if (!leaseOwners.getOrDefault(runId, "").equals(workerId)
            || expiresAt == null
            || !expiresAt.isAfter(at)) {
            throw new PlatformException(PlatformException.Code.CONFLICT, "Run lease is missing, expired, or owned elsewhere");
        }
    }

    private void clearLease(String runId) {
        leaseOwners.remove(runId);
        leaseExpirations.remove(runId);
    }

    private static String key(String sessionId, String idempotencyKey) {
        return sessionId + "\n" + idempotencyKey;
    }
}
