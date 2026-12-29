package com.agentx.platform.server.worker;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.approval.ApprovalCheckpoint;
import com.agentx.platform.core.approval.ApprovalResumeService;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.time.Clock;
import java.time.Instant;

/**
 * Database-backed run dispatcher for a single deployment replica.
 *
 * <p>Workers reclaim queued runs on startup, renew leases for active runs and
 * fail RUNNING runs whose lease expired. They deliberately do not retry an
 * expired run because an agent turn may already have performed side effects.
 * Claiming is safe with multiple replicas because the queued to running update
 * is atomic.</p>
 */
@Component
@ConditionalOnProperty(prefix = "agentx.worker", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RunWorker {

    private static final Logger log = LoggerFactory.getLogger(RunWorker.class);

    private final RunService runs;
    private final ApprovalResumeService resumes;
    private final WorkerSlots slots;
    private final long pollIntervalMs;
    private final long leaseTtlMs;
    private final String workerId;
    private final ScheduledExecutorService dispatcher;
    private final ExecutorService executors;
    private final Set<String> active = ConcurrentHashMap.newKeySet();
    private final Clock clock;

    private volatile ScheduledFuture<?> polling;

    public RunWorker(
        RunService runs,
        ApprovalResumeService resumes,
        WorkerSlots slots,
        Clock clock,
        @Value("${agentx.worker.poll-interval-ms:200}") long pollIntervalMs,
        @Value("${agentx.worker.lease-ttl-ms:30000}") long leaseTtlMs
    ) {
        if (pollIntervalMs < 10) {
            throw new IllegalArgumentException("agentx.worker.poll-interval-ms must be at least 10");
        }
        if (leaseTtlMs < pollIntervalMs * 3) {
            throw new IllegalArgumentException("agentx.worker.lease-ttl-ms must be at least three poll intervals");
        }
        this.runs = runs;
        this.resumes = resumes;
        this.slots = slots;
        this.clock = clock;
        this.pollIntervalMs = pollIntervalMs;
        this.leaseTtlMs = leaseTtlMs;
        this.workerId = "worker-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        AtomicInteger sequence = new AtomicInteger();
        this.dispatcher = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "agentx-run-dispatcher");
            thread.setDaemon(true);
            return thread;
        });
        // Waiting runs can temporarily exceed the execution concurrency, so
        // the pool may grow up to the active-run ceiling enforced by WorkerSlots.
        this.executors = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "agentx-run-worker-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    void onReady() {
        if (polling == null) {
            polling = dispatcher.scheduleWithFixedDelay(this::pollSafely, 0, pollIntervalMs, TimeUnit.MILLISECONDS);
        }
    }

    @PreDestroy
    void stop() {
        ScheduledFuture<?> activePolling = polling;
        if (activePolling != null) {
            activePolling.cancel(false);
        }
        dispatcher.shutdownNow();
        executors.shutdown();
        try {
            if (!dispatcher.awaitTermination(5, TimeUnit.SECONDS)) {
                dispatcher.shutdownNow();
            }
            if (!executors.awaitTermination(5, TimeUnit.SECONDS)) {
                executors.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executors.shutdownNow();
        }
    }

    private void pollSafely() {
        try {
            poll();
        } catch (RuntimeException e) {
            log.error("Run worker poll failed", e);
        }
    }

    private void poll() {
        int reaped = runs.failExpiredRuns(clock.instant(), 100);
        if (reaped > 0) {
            log.warn("Worker {} failed {} run(s) with expired leases", workerId, reaped);
        }
        renewActiveLeases();

        int available = slots.claimCapacity();
        if (available < 1) {
            return;
        }
        List<String> runIds = runs.queuedRunIds(available);
        for (String runId : runIds) {
            if (!slots.tryReserve()) {
                return;
            }
            AgentRun claimed;
            try {
                claimed = runs.claimForExecution(
                    runId, workerId, clock.instant().plusMillis(leaseTtlMs));
            } catch (PlatformException e) {
                slots.releaseReservation();
                if (e.code() != PlatformException.Code.CONFLICT) {
                    log.warn("Could not claim queued run {}", runId, e);
                }
                continue;
            } catch (RuntimeException e) {
                slots.releaseReservation();
                log.error("Could not claim queued run {}", runId, e);
                continue;
            }
            boolean registered = false;
            try {
                slots.register(runId);
                registered = true;
                active.add(runId);
                executors.submit(() -> execute(claimed));
            } catch (RuntimeException e) {
                active.remove(runId);
                if (registered) {
                    slots.finish(runId);
                } else {
                    slots.releaseReservation();
                }
                log.error("Could not submit claimed run {}", runId, e);
            }
        }
        resumeReady();
    }

    /**
     * Claims checkpoints whose approval left PENDING and whose Run lease is
     * available. The claim transaction takes over the Run lease, so completion
     * events and terminal transitions continue to use the normal lease fence.
     */
    private void resumeReady() {
        if (resumes == null) {
            return;
        }
        int available = slots.claimCapacity();
        if (available < 1) {
            return;
        }
        List<ApprovalCheckpoint> ready = resumes.findResumable(available);
        for (ApprovalCheckpoint checkpoint : ready) {
            if (!slots.tryReserve()) {
                return;
            }
            if (!active.add(checkpoint.runId())) {
                slots.releaseReservation();
                continue;
            }
            try {
                var claimed = resumes.claim(
                    checkpoint.checkpointId(),
                    workerId,
                    clock.instant().plusMillis(leaseTtlMs));
                if (claimed.isEmpty()) {
                    active.remove(checkpoint.runId());
                    slots.releaseReservation();
                    continue;
                }
                boolean registered = false;
                try {
                    slots.register(checkpoint.runId());
                    registered = true;
                    executors.submit(() -> executeResume(claimed.get()));
                } catch (RuntimeException submitFailure) {
                    active.remove(checkpoint.runId());
                    if (registered) {
                        slots.finish(checkpoint.runId());
                    } else {
                        slots.releaseReservation();
                    }
                    log.error("Could not submit resumed checkpoint {}",
                        checkpoint.checkpointId(), submitFailure);
                }
            } catch (RuntimeException claimFailure) {
                active.remove(checkpoint.runId());
                slots.releaseReservation();
                log.warn("Could not claim resume checkpoint {}",
                    checkpoint.checkpointId(), claimFailure);
            }
        }
    }

    private void execute(AgentRun run) {
        try {
            runs.executeClaimed(run, workerId);
        } catch (RuntimeException e) {
            log.error("Run {} failed outside the agent runtime; it remains in its current state", run.runId(), e);
        } finally {
            active.remove(run.runId());
            slots.finish(run.runId());
        }
    }

    private void executeResume(ApprovalCheckpoint checkpoint) {
        try {
            resumes.executeClaimed(checkpoint, workerId);
        } catch (RuntimeException e) {
            log.error("Resumed approval checkpoint {} failed outside the continuation",
                checkpoint.checkpointId(), e);
        } finally {
            active.remove(checkpoint.runId());
            slots.finish(checkpoint.runId());
        }
    }

    private void renewActiveLeases() {
        for (String runId : List.copyOf(active)) {
            try {
                boolean renewed = runs.renewLease(
                    runId, workerId, clock.instant().plusMillis(leaseTtlMs));
                if (!renewed) {
                    active.remove(runId);
                    log.warn("Worker {} lost the lease for run {}", workerId, runId);
                }
            } catch (RuntimeException e) {
                log.warn("Worker {} could not renew the lease for run {}", workerId, runId, e);
            }
        }
    }
}
