package com.agentx.platform.core.event;

/**
 * Best-effort wake-up hint for subscribers after a run event was appended.
 *
 * <p>The persisted event table is always the source of truth. A notification
 * may carry the run id so a subscriber can wake up and re-read persisted
 * events, but it must never carry event bodies, deltas, prompts or tool data.
 * Implementations must not throw: a failed hint has to leave the event
 * transaction and the polling fallback untouched.</p>
 *
 * <p>Callers invoke this inside the transaction that inserts the event. A
 * transactional implementation (for example PostgreSQL {@code pg_notify})
 * therefore delivers only when the event commits and delivers nothing when
 * the transition rolls back.</p>
 */
@FunctionalInterface
public interface RunEventNotifier {

    /** Hints subscribers that {@code runId} may have new persisted events. */
    void runEventAppended(String runId);

    /** Default: polling only, no notification. */
    RunEventNotifier NOOP = runId -> {
    };
}
