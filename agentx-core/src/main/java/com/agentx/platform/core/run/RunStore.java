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

    AgentRun create(AgentRun queuedRun);

    AgentRun markRunning(String runId, Instant startedAt);

    void appendMessageDelta(String runId, String text, Instant occurredAt);

    AgentRun succeed(String runId, String reply, Instant completedAt);

    AgentRun fail(String runId, String reply, String error, Instant completedAt);

    Optional<AgentRun> findById(String runId);

    List<RunEvent> events(String runId);
}
