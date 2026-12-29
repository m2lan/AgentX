package com.agentx.platform.server.stream;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * In-process, generation-based wake-up signal for SSE pumps.
 *
 * <p>A PostgreSQL {@code NOTIFY} payload only names a run; it wakes waiting
 * pumps so they re-read persisted events. Notifications can arrive before a
 * pump registers, between reading state and reading events, or while no
 * subscriber exists, so each watch tracks a per-run generation instead of
 * relying on a one-shot signal. Missing signals (listener disabled, connection
 * dropped or a non-PostgreSQL database) simply time out into the caller's
 * normal polling interval.</p>
 */
public final class RunEventWakeup {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final Map<String, Slot> slots = new HashMap<>();

    /**
     * Registers interest in a run. Callers must take {@link Watch#version()}
     * before reading persisted state and events, then use that value with
     * {@link Watch#awaitChange(long, long)}.
     */
    public Watch watch(String runId) {
        if (runId == null || runId.isBlank()) {
            throw new IllegalArgumentException("runId is required");
        }
        lock.lock();
        try {
            Slot slot = slots.computeIfAbsent(runId, ignored -> new Slot());
            slot.watchers++;
        } finally {
            lock.unlock();
        }
        return new Watch(runId);
    }

    /**
     * Signals that {@code runId} may have new persisted events. Unknown and
     * inactive runs are ignored; there is nothing to wake in that case.
     */
    public void signal(String runId) {
        if (runId == null || runId.isBlank()) {
            return;
        }
        lock.lock();
        try {
            Slot slot = slots.get(runId);
            if (slot == null) {
                return;
            }
            slot.generation++;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** Number of active watches; diagnostics and tests only. */
    public int activeWatches() {
        lock.lock();
        try {
            int total = 0;
            for (Slot slot : slots.values()) {
                total += slot.watchers;
            }
            return total;
        } finally {
            lock.unlock();
        }
    }

    private static final class Slot {
        private long generation;
        private int watchers;
    }

    /** A run-specific watch; always close it when the SSE pump ends. */
    public final class Watch implements AutoCloseable {

        private final String runId;
        private boolean closed;

        private Watch(String runId) {
            this.runId = runId;
        }

        /** Current wake-up generation for this run. */
        public long version() {
            lock.lock();
            try {
                Slot slot = slots.get(runId);
                return slot == null ? 0L : slot.generation;
            } finally {
                lock.unlock();
            }
        }

        /**
         * Blocks until this run's generation differs from {@code observedVersion}
         * or the timeout elapses. Returns true when a signal was observed.
         */
        public boolean awaitChange(long observedVersion, long timeoutMillis)
            throws InterruptedException {
            long remaining = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, timeoutMillis));
            lock.lock();
            try {
                if (closed) {
                    return false;
                }
                Slot slot = slots.get(runId);
                if (slot == null) {
                    return false;
                }
                while (slot.generation == observedVersion) {
                    if (remaining <= 0L) {
                        return false;
                    }
                    remaining = changed.awaitNanos(remaining);
                }
                return true;
            } finally {
                lock.unlock();
            }
        }

        @Override
        public void close() {
            lock.lock();
            try {
                if (closed) {
                    return;
                }
                closed = true;
                Slot slot = slots.get(runId);
                if (slot != null) {
                    slot.watchers--;
                    if (slot.watchers <= 0) {
                        slots.remove(runId);
                    }
                }
            } finally {
                lock.unlock();
            }
        }
    }
}
