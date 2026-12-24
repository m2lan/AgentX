package com.agentx.platform.server.worker;

import com.agentx.platform.core.approval.ToolApprovalService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Periodically redacts arguments of old terminal tool approvals while keeping
 * the approval audit rows. PENDING and APPROVED rows are never redacted.
 */
@Component
@ConditionalOnProperty(prefix = "agentx.approval", name = "retention-enabled", havingValue = "true", matchIfMissing = true)
public class ApprovalRetentionWorker {

    private static final Logger log = LoggerFactory.getLogger(ApprovalRetentionWorker.class);

    private final ToolApprovalService approvals;
    private final Clock clock;
    private final long retentionMs;
    private final long checkIntervalMs;
    private final ScheduledExecutorService scheduler;
    private ScheduledFuture<?> scheduled;

    public ApprovalRetentionWorker(
        ToolApprovalService approvals,
        Clock clock,
        @Value("${agentx.approval.retention-ms:86400000}") long retentionMs,
        @Value("${agentx.approval.retention-check-interval-ms:60000}") long checkIntervalMs
    ) {
        if (retentionMs <= 0) {
            throw new IllegalArgumentException("agentx.approval.retention-ms must be positive");
        }
        if (checkIntervalMs < 1_000) {
            throw new IllegalArgumentException(
                "agentx.approval.retention-check-interval-ms must be at least 1000");
        }
        this.approvals = approvals;
        this.clock = clock;
        this.retentionMs = retentionMs;
        this.checkIntervalMs = checkIntervalMs;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "agentx-approval-retention");
            thread.setDaemon(true);
            return thread;
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    void onReady() {
        if (scheduled == null) {
            scheduled = scheduler.scheduleWithFixedDelay(
                this::purgeSafely, checkIntervalMs, checkIntervalMs, TimeUnit.MILLISECONDS);
        }
    }

    @PreDestroy
    void stop() {
        if (scheduled != null) {
            scheduled.cancel(false);
        }
        scheduler.shutdownNow();
    }

    int purgeSafely() {
        try {
            int count = approvals.redactTerminalArgumentsBefore(clock.instant().minusMillis(retentionMs));
            if (count > 0) {
                log.info("Redacted arguments on {} expired terminal tool approval(s)", count);
            }
            return count;
        } catch (RuntimeException failure) {
            log.warn("Tool approval argument retention sweep failed ({})",
                failure.getClass().getSimpleName());
            return 0;
        }
    }
}
