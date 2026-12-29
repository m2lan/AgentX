package com.agentx.platform.core.run;

import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.core.pricing.ModelCost;
import com.agentx.platform.core.runtime.ModelUsage;
import com.agentx.platform.core.runtime.RetrievalCitation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Aggregate port for a run and its ordered event journal.
 *
 * <p>Each state transition and its corresponding public event must be
 * committed atomically by the implementation. A successful transition must
 * not be observable without its event, or vice versa.</p>
 */
public interface RunStore {

    String LEASE_EXPIRED_ERROR = "Run lease expired before completion";

    /**
     * Creates the run and its queued event. If {@code idempotencyKey} is not null
     * and already exists for this session, returns the existing run with
     * {@code created=false} without writing anything.
     */
    RunCreation create(AgentRun queuedRun, String idempotencyKey);

    default RunCreation create(AgentRun queuedRun) {
        return create(queuedRun, null);
    }

    /**
     * Looks up the run previously created under this session's idempotency
     * key without consuming a new run or changing any state. A null key or
     * session has no match.
     */
    Optional<AgentRun> findByIdempotencyKey(String sessionId, String idempotencyKey);

    AgentRun markRunning(String runId, String workerId, Instant startedAt, Instant leaseExpiresAt);

    boolean renewLease(
        String runId,
        String workerId,
        Instant now,
        Instant newLeaseExpiresAt
    );

    /**
     * Releases the worker lease when a RUNNING run is suspended at a durable
     * approval checkpoint. The run remains RUNNING and the checkpoint worker
     * takes over its lease only after the approval leaves PENDING.
     */
    default boolean releaseLeaseForSuspension(
        String runId,
        String workerId,
        Instant now
    ) {
        return false;
    }

    void appendMessageDelta(String runId, String workerId, String text, Instant occurredAt);

    /**
     * Appends one platform-owned tool lifecycle event while the worker still
     * holds the run lease. Tool arguments and results are intentionally not
     * written to the public event journal.
     */
    void appendToolEvent(
        String runId,
        String workerId,
        String eventType,
        String toolCallId,
        String toolName,
        String error,
        Instant occurredAt
    );

    /**
     * Appends the token usage reported for one model call under the worker's
     * live lease. Only numeric accounting metadata is public; prompts and model
     * content are not included.
     */
    void appendModelUsage(
        String runId,
        String workerId,
        ModelUsage usage,
        Instant occurredAt
    );

    /**
     * Appends the platform-estimated cost derived from one accepted usage
     * report under the worker's live lease. It contains accounting metadata
     * and configured unit prices only, never prompts or model content.
     */
    void appendModelCost(
        String runId,
        String workerId,
        ModelCost cost,
        Instant occurredAt
    );

    /**
     * Appends one bounded retrieval-completed event under the live worker
     * lease. Event data contains locating metadata and safe excerpts only;
     * vectors, credentials and unmatched chunks must never be included.
     */
    default void appendRetrievalCompleted(
        String runId,
        String workerId,
        String toolCallId,
        List<RetrievalCitation> citations,
        Instant occurredAt
    ) {
        throw new UnsupportedOperationException(
            "Retrieval events are not supported by this run store");
    }

    AgentRun succeed(String runId, String workerId, String reply, Instant completedAt);

    AgentRun fail(String runId, String workerId, String reply, String error, Instant completedAt);

    /**
     * Fails RUNNING runs whose lease has expired. It never silently retries an
     * agent turn that may already have performed side effects.
     *
     * @return number of runs transitioned to FAILED
     */
    int failExpiredRuns(Instant now, int limit);

    /**
     * Cancels a queued or running run. Cancelling an already cancelled run is
     * idempotent; cancelling a succeeded/failed run is a conflict.
     */
    AgentRun cancel(String runId, Instant cancelledAt);

    Optional<AgentRun> findById(String runId);

    List<RunEvent> events(String runId);

    List<RunEvent> eventsAfter(String runId, long afterSequence);

    List<String> findQueuedRunIds(int limit);

    /**
     * Returns successful runs from the same session, newest first, excluding
     * the run currently being executed. Only completed replies are eligible
     * conversation history.
     */
    List<AgentRun> recentSucceededRuns(
        String sessionId,
        String excludeRunId,
        Instant completedBefore,
        int limit
    );

    /**
     * Lists runs of one session in (createdAt DESC, runId DESC) keyset order.
     * The caller must have authorized the session before invoking this read.
     */
    List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit
    );

    /**
     * Same keyset read as {@link #listBySession(String, Instant, String, int)},
     * optionally narrowed by an exact run status. A null status preserves the
     * unfiltered order and page size.
     */
    default List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit,
        RunStatus status
    ) {
        if (status == null) {
            return listBySession(sessionId, beforeCreatedAt, beforeRunId, limit);
        }
        throw new UnsupportedOperationException("Filtered run list is not supported");
    }

    /**
     * Same keyset read, optionally narrowed by run status and a strict lower
     * bound on createdAt before limiting.
     */
    default List<AgentRun> listBySession(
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

    /**
     * Same keyset read, optionally narrowed by status and strict createdAt
     * lower/upper bounds before limiting.
     */
    default List<AgentRun> listBySession(
        String sessionId,
        Instant beforeCreatedAt,
        String beforeRunId,
        int limit,
        RunStatus status,
        Instant createdAfter,
        Instant createdBefore
    ) {
        if (createdAfter == null && createdBefore == null) {
            return listBySession(
                sessionId, beforeCreatedAt, beforeRunId, limit, status);
        }
        throw new UnsupportedOperationException(
            "Run createdAt range filtering is not supported");
    }

    /**
     * Lists runs owned by one exact tenant/workspace/user/agent principal,
     * newest first with optional status/createdAt range and keyset position.
     */
    default List<AgentRun> listOwned(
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
        throw new UnsupportedOperationException(
            "Owned run listing is not supported");
    }
}
