package com.agentx.platform.server.audit;

import com.agentx.platform.core.audit.AuditSiemCursorStore;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.audit.ToolCallAuditForwardService;
import com.agentx.platform.core.auth.Principal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Optional single-writer automatic SIEM delivery loop. It walks scoped audit
 * metadata in ascending order and advances a durable cursor after the webhook
 * confirms a page. A DB lease prevents concurrent instances from delivering
 * the same unexpired tick; at-least-once delivery is possible after a crash
 * between webhook success and cursor commit, so receivers must deduplicate by
 * their own event key. No hidden retries beyond the next scheduled tick occur.
 */
public final class AuditSiemScheduler implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AuditSiemScheduler.class);
    private static final Duration PRINCIPAL_LIFETIME = Duration.ofHours(1);

    private final ToolCallAuditForwardService forward;
    private final AuditSiemDeliveryService delivery;
    private final AuditSiemCursorStore cursors;
    private final AuditSiemScheduleSettings schedule;
    private final int maxRows;
    private final Clock clock;
    private final String owner;
    private final ScheduledExecutorService executor;
    private final AtomicBoolean started = new AtomicBoolean();
    private volatile Instant lastAttemptAt;
    private volatile Instant lastSuccessAt;
    private volatile Instant lastFailureAt;
    private volatile String lastError;
    private volatile int lastRows;
    private volatile boolean lastLeaseSkipped;

    public AuditSiemScheduler(
        ToolCallAuditForwardService forward,
        AuditSiemDeliveryService delivery,
        AuditSiemCursorStore cursors,
        AuditSiemScheduleSettings schedule,
        AuditSiemSettings settings,
        Clock clock
    ) {
        this(
            forward,
            delivery,
            cursors,
            schedule,
            settings,
            clock,
            "siem-" + UUID.randomUUID(),
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "agentx-audit-siem");
                thread.setDaemon(true);
                return thread;
            })
        );
    }

    AuditSiemScheduler(
        ToolCallAuditForwardService forward,
        AuditSiemDeliveryService delivery,
        AuditSiemCursorStore cursors,
        AuditSiemScheduleSettings schedule,
        AuditSiemSettings settings,
        Clock clock,
        String owner,
        ScheduledExecutorService executor
    ) {
        this.forward = Objects.requireNonNull(forward, "forward");
        this.delivery = Objects.requireNonNull(delivery, "delivery");
        this.cursors = Objects.requireNonNull(cursors, "cursors");
        this.schedule = Objects.requireNonNull(schedule, "schedule");
        this.maxRows = Objects.requireNonNull(settings, "settings").maxRows();
        this.clock = Objects.requireNonNull(clock, "clock");
        this.owner = Objects.requireNonNull(owner, "owner");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    public void start() {
        if (!started.compareAndSet(false, true)) return;
        executor.scheduleWithFixedDelay(
            this::runSafely,
            0,
            schedule.interval().toMillis(),
            TimeUnit.MILLISECONDS
        );
    }

    public AuditSiemRuntimeStatus runtimeStatus() {
        return new AuditSiemRuntimeStatus(
            lastAttemptAt, lastSuccessAt, lastFailureAt,
            lastError, lastRows, lastLeaseSkipped);
    }

    /**
     * One bounded tick for tests or embedding. Throws when delivery/read fails
     * after releasing the lease; the scheduled loop catches and logs instead.
     */
    public Tick runOnce() {
        Instant now = clock.instant();
        lastAttemptAt = now;
        lastLeaseSkipped = false;
        Optional<AuditSiemCursorStore.ClaimedCursor> claimed =
            cursors.tryClaim(owner, now, now.plus(schedule.lease()));
        if (claimed.isEmpty()) {
            lastLeaseSkipped = true;
            return new Tick(0, false, true);
        }
        try {
            Principal principal = new Principal(
                schedule.tenantId(),
                schedule.workspaceId(),
                "agentx-siem",
                schedule.agentId(),
                "siem-scheduler",
                now.plus(PRINCIPAL_LIFETIME),
                Set.of("auditor")
            );
            List<ToolCallAudit> rows = forward.page(
                principal, claimed.get().cursorToken(), maxRows);
            if (rows.isEmpty()) {
                cursors.release(owner, clock.instant());
                lastSuccessAt = clock.instant();
                lastRows = 0;
                lastError = null;
                return new Tick(0, false, false);
            }
            int delivered = delivery.deliverPage(
                schedule.tenantId(), schedule.workspaceId(), rows);
            String nextCursor = ToolCallAuditForwardService.cursorOf(rows.get(rows.size() - 1));
            boolean committed = cursors.complete(owner, nextCursor, clock.instant());
            if (!committed) {
                log.warn("SIEM audit delivery cursor lease was lost before commit");
            }
            lastSuccessAt = clock.instant();
            lastRows = delivered;
            lastError = null;
            return new Tick(delivered, delivered > 0, false);
        } catch (RuntimeException failure) {
            try {
                cursors.release(owner, clock.instant());
            } catch (RuntimeException releaseFailure) {
                log.warn("SIEM audit delivery lease release failed");
            }
            lastFailureAt = clock.instant();
            lastError = failure.getClass().getSimpleName();
            throw failure;
        }
    }

    private void runSafely() {
        try {
            Tick tick = runOnce();
            if (tick.rows() > 0) {
                log.info("SIEM audit delivery delivered {} metadata rows", tick.rows());
            }
        } catch (RuntimeException failure) {
            log.warn("SIEM audit scheduled tick failed ({})",
                failure.getClass().getSimpleName());
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }

    /**
     * @param rows rows delivered in this tick
     * @param delivered whether the webhook accepted at least one row
     * @param skipped true when another worker held the delivery lease
     */
    public record Tick(int rows, boolean delivered, boolean skipped) {
    }
}
