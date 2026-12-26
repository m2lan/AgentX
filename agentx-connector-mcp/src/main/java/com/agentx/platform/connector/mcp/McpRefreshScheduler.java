package com.agentx.platform.connector.mcp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Optional fixed-delay background re-discovery of the configured MCP tool
 * catalog. Each tick is independent: failures keep the previous snapshot and
 * are retried on the next tick. This is not a durable queue or notification
 * handler.
 */
public final class McpRefreshScheduler implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(McpRefreshScheduler.class);

    private final McpConnector connector;
    private final long intervalMs;
    private final AtomicBoolean started = new AtomicBoolean();
    private volatile ScheduledExecutorService executor;

    public McpRefreshScheduler(McpConnector connector, long intervalMs) {
        this.connector = Objects.requireNonNull(connector, "connector");
        if (intervalMs < 1000 || intervalMs > 86_400_000) {
            throw new IllegalArgumentException(
                "MCP refresh interval must be between 1000 and 86400000 ms");
        }
        this.intervalMs = intervalMs;
    }

    public void start() {
        if (!started.compareAndSet(false, true)) {
            return;
        }
        ScheduledExecutorService scheduled = Executors.newSingleThreadScheduledExecutor(
            runnable -> {
                Thread thread = new Thread(runnable, "agentx-mcp-refresh");
                thread.setDaemon(true);
                return thread;
            });
        executor = scheduled;
        scheduled.scheduleWithFixedDelay(
            this::tick, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    void tick() {
        try {
            McpRefreshResult result = connector.refreshTools();
            log.info("MCP tool catalog refreshed ({} servers, {} read-only tools, {} write tools)",
                result.servers(), result.readOnlyTools(), result.writeTools());
        } catch (RuntimeException failure) {
            log.warn("MCP tool refresh failed ({})", failure.getClass().getSimpleName());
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
