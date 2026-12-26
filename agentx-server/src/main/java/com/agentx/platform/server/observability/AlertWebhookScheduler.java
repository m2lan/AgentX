package com.agentx.platform.server.observability;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Optional fixed-delay background delivery of the current alert evaluation.
 * Each tick is independent, has no dedupe/history and swallows delivery
 * failures so the next tick can retry. Not a durable queue.
 */
public final class AlertWebhookScheduler implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AlertWebhookScheduler.class);

    private final AlertWebhookDeliveryService delivery;
    private final Duration interval;
    private final AtomicBoolean started = new AtomicBoolean();
    private volatile ScheduledExecutorService executor;

    public AlertWebhookScheduler(
        AlertWebhookDeliveryService delivery,
        Duration interval
    ) {
        this.delivery = Objects.requireNonNull(delivery, "delivery");
        this.interval = Objects.requireNonNull(interval, "interval");
        if (interval.toMillis() < 1000 || interval.toMillis() > 86_400_000) {
            throw new IllegalArgumentException("alert webhook interval must be between 1000 and 86400000 ms");
        }
    }

    public void start() {
        if (!started.compareAndSet(false, true)) {
            return;
        }
        ScheduledExecutorService scheduled = Executors.newSingleThreadScheduledExecutor(
            runnable -> {
                Thread thread = new Thread(runnable, "agentx-alert-webhook");
                thread.setDaemon(true);
                return thread;
            });
        executor = scheduled;
        scheduled.scheduleWithFixedDelay(
            this::tick, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    void tick() {
        try {
            delivery.deliver();
        } catch (RuntimeException failure) {
            log.warn("Alert webhook delivery failed ({})", failure.getClass().getSimpleName());
        }
    }

    @Override
    public void close() {
        started.set(false);
        ScheduledExecutorService scheduled = executor;
        if (scheduled != null) {
            scheduled.shutdownNow();
        }
    }
}
