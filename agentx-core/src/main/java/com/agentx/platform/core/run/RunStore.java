package com.agentx.platform.core.run;

import com.agentx.platform.protocol.RunEvent;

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

    /**
     * Creates the run and its queued event. If {@code idempotencyKey} is not null
     * and already exists for this session, returns the existing run with
     * {@code created=false} without writing anything.
     */
    RunCreation create(AgentRun queuedRun, String idempotencyKey);

    default RunCreation create(AgentRun queuedRun) {
        return create(queuedRun, null);
    }

    AgentRun markRunning(String runId, Instant startedAt);

    void appendMessageDelta(String runId, String text, Instant occurredAt);

    AgentRun succeed(String runId, String reply, Instant completedAt);

    AgentRun fail(String runId, String reply, String error, Instant completedAt);

    /**
     * Cancels a queued or running run. Cancelling an already cancelled run is
     * idempotent; cancelling a succeeded/failed run is a conflict.
     */
    AgentRun cancel(String runId, Instant cancelledAt);

    Optional<AgentRun> findById(String runId);

    List<RunEvent> events(String runId);

    List<RunEvent> eventsAfter(String runId, long afterSequence);

    List<String> findQueuedRunIds(int limit);
}
