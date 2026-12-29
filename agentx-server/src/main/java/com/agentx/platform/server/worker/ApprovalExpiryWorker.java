package com.agentx.platform.server.worker;

import com.agentx.platform.core.approval.ApprovalCheckpointStore;
import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Periodic TTL expiry for durable write-tool approvals.
 *
 * <p>Approvals are expired with one conditional UPDATE per row, so concurrent
 * replicas append at most one {@code approval.decided(expired)} event. The
 * existing resume worker observes EXPIRED checkpoints, fails the parent Run
 * without invoking the write tool, and completes the checkpoint.</p>
 */
@Component
@ConditionalOnProperty(
    prefix = "agentx.approval",
    name = "durable-resume",
    havingValue = "true"
)
public class ApprovalExpiryWorker {

    private static final Logger log = LoggerFactory.getLogger(ApprovalExpiryWorker.class);
    private static final int BATCH_LIMIT = 100;

    private final ToolApprovalStore approvals;
    private final ApprovalCheckpointStore checkpoints;
    private final Clock clock;
    private final long ttlMs;
    private final long checkIntervalMs;
    private final ScheduledExecutorService scheduler;
    private ScheduledFuture<?> scheduled;

    public ApprovalExpiryWorker(
        ToolApprovalStore approvals,
        ApprovalCheckpointStore checkpoints,
        Clock clock,
        @Value("${agentx.approval.ttl-ms:120000}") long ttlMs,
        @Value("${agentx.approval.expiry-check-interval-ms:5000}") long checkIntervalMs
    ) {
        if (ttlMs <= 0) {
            throw new IllegalArgumentException("agentx.approval.ttl-ms must be positive");
        }
        if (checkIntervalMs < 50) {
            throw new IllegalArgumentException(
                "agentx.approval.expiry-check-interval-ms must be at least 50");
        }
        this.approvals = approvals;
        this.checkpoints = checkpoints;
        this.clock = clock;
        this.ttlMs = ttlMs;
        this.checkIntervalMs = checkIntervalMs;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "agentx-approval-expiry");
            thread.setDaemon(true);
            return thread;
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    void onReady() {
        if (scheduled == null) {
            scheduled = scheduler.scheduleWithFixedDelay(
                this::sweepSafely, checkIntervalMs, checkIntervalMs, TimeUnit.MILLISECONDS);
        }
    }

    @PreDestroy
    void stop() {
        if (scheduled != null) {
            scheduled.cancel(false);
        }
        scheduler.shutdownNow();
    }

    /**
     * Runs one bounded expiry and orphan-cleanup pass. Package-visible so tests
     * can advance a controlled clock and trigger it deterministically.
     */
    int sweepSafely() {
        try {
            Instant now = clock.instant();
            List<ToolApproval> expired = approvals.expirePendingBefore(
                now.minusMillis(ttlMs), now, BATCH_LIMIT);
            if (!expired.isEmpty()) {
                log.info("Expired {} durable tool approval(s) after TTL", expired.size());
            }
            int converged = checkpoints.reconcileTerminalRuns(now, BATCH_LIMIT);
            if (converged > 0) {
                log.info("Converged {} orphaned approval checkpoint(s)", converged);
            }
            return expired.size() + converged;
        } catch (RuntimeException failure) {
            log.warn("Approval expiry sweep failed ({})",
                failure.getClass().getSimpleName());
            return 0;
        }
    }
}
