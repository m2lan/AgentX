package com.agentx.platform.server.worker;

import com.agentx.platform.core.approval.ToolApprovalWaitListener;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * Execution-slot accounting shared by {@link RunWorker} and the blocking
 * approval gate.
 *
 * <p>A claimed run normally holds one of {@code concurrency} permits. While a
 * run is blocked polling for a human approval it releases that permit so the
 * dispatcher can claim other work. When the wait ends it acquires a permit
 * again before the runtime continues. The waiting thread still exists; the
 * optional {@code maxActiveRuns} ceiling (which includes waiting runs) bounds
 * how many such threads this worker can create. This is in-process slot
 * release, not a durable suspend/resume protocol: the run stays RUNNING and
 * the normal lease/heartbeat rules still apply.</p>
 */
public final class WorkerSlots implements ToolApprovalWaitListener {

    private final Semaphore permits;
    private final int maxActiveRuns;
    private final ConcurrentHashMap<String, Slot> slots = new ConcurrentHashMap<>();

    public WorkerSlots(int concurrency, int maxActiveRuns) {
        if (concurrency < 1 || concurrency > 64) {
            throw new IllegalArgumentException("agentx.worker.concurrency must be between 1 and 64");
        }
        if (maxActiveRuns < concurrency) {
            throw new IllegalArgumentException(
                "agentx.worker.max-active-runs must be at least agentx.worker.concurrency");
        }
        this.permits = new Semaphore(concurrency);
        this.maxActiveRuns = maxActiveRuns;
    }

    /**
     * How many more queued runs this worker may claim now. A waiting run has
     * released its permit but still counts against the active-run ceiling.
     */
    public int claimCapacity() {
        return Math.max(0, Math.min(permits.availablePermits(), maxActiveRuns - slots.size()));
    }

    /**
     * Reserves one execution permit before the store claim. Call
     * {@link #releaseReservation()} if the claim loses or fails.
     */
    public boolean tryReserve() {
        return permits.tryAcquire();
    }

    public void releaseReservation() {
        permits.release();
    }

    /**
     * Registers a successfully claimed run that already holds a reserved
     * permit.
     */
    public void register(String runId) {
        if (slots.putIfAbsent(runId, new Slot()) != null) {
            throw new IllegalStateException("Run is already registered with this worker");
        }
    }

    /**
     * Removes a finished execution and returns its permit unless it was
     * already returned when the run entered an approval wait.
     */
    public void finish(String runId) {
        Slot slot = slots.remove(runId);
        if (slot == null) {
            return;
        }
        boolean release = false;
        synchronized (slot) {
            slot.finished = true;
            if (slot.permitHeld) {
                slot.permitHeld = false;
                release = true;
            }
        }
        if (release) {
            permits.release();
        }
    }

    @Override
    public void approvalWaitStarted(String runId) {
        Slot slot = slots.get(runId);
        if (slot == null) {
            return;
        }
        boolean release = false;
        synchronized (slot) {
            if (slot.finished) {
                return;
            }
            slot.waiting++;
            if (slot.permitHeld) {
                slot.permitHeld = false;
                release = true;
            }
        }
        if (release) {
            permits.release();
        }
    }

    @Override
    public void approvalWaitEnded(String runId) {
        Slot slot = slots.get(runId);
        if (slot == null) {
            return;
        }
        boolean acquire = false;
        synchronized (slot) {
            if (slot.finished || slot.waiting == 0) {
                return;
            }
            slot.waiting--;
            if (slot.waiting == 0 && !slot.permitHeld && !slot.acquiring) {
                slot.acquiring = true;
                acquire = true;
            }
        }
        if (!acquire) {
            return;
        }
        boolean interrupted = false;
        try {
            permits.acquire();
        } catch (InterruptedException e) {
            interrupted = true;
        }
        boolean release = false;
        synchronized (slot) {
            slot.acquiring = false;
            if (slot.finished) {
                release = true;
            } else if (slot.waiting > 0) {
                // Another wait began while this call was acquiring: return
                // the permit and let the last waiter acquire when it ends.
                release = true;
            } else if (!interrupted) {
                slot.permitHeld = true;
            }
        }
        if (release) {
            permits.release();
        }
        if (interrupted) {
            // Leave the slot without a permit. The interrupted runtime call
            // stops without invoking the write tool; finish() will not release
            // anything because the permit was already returned at wait start.
            Thread.currentThread().interrupt();
        }
    }

    int registeredRunCount() {
        return slots.size();
    }

    private static final class Slot {
        private boolean permitHeld = true;
        private boolean finished;
        private boolean acquiring;
        private int waiting;
    }
}
