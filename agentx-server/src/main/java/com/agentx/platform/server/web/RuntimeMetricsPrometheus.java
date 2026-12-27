package com.agentx.platform.server.web;

import com.agentx.platform.core.metrics.RuntimeMetricsSnapshot;

import java.math.BigDecimal;
import java.lang.management.ClassLoadingMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Renders the admin operational snapshot as Prometheus text exposition.
 * Every scrape is a fresh point-in-time snapshot; there is no in-process
 * time-series buffer. Only aggregate counts and sums are exposed.
 */
public final class RuntimeMetricsPrometheus {

    private static final String CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";

    private RuntimeMetricsPrometheus() {
    }

    public static String contentType() {
        return CONTENT_TYPE;
    }

    public static String render(RuntimeMetricsSnapshot snapshot, Instant generatedAt) {
        return render(snapshot, generatedAt, "unknown");
    }

    public static String render(
        RuntimeMetricsSnapshot snapshot,
        Instant generatedAt,
        String applicationVersion
    ) {
        return render(snapshot, generatedAt, applicationVersion, null);
    }

    public static String render(
        RuntimeMetricsSnapshot snapshot,
        Instant generatedAt,
        String applicationVersion,
        Instant startedAt
    ) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(generatedAt, "generatedAt");
        Objects.requireNonNull(applicationVersion, "applicationVersion");
        StringBuilder out = new StringBuilder();
        longFamily(out, "agentx_runs", "status", "AgentX runs by status.", "gauge",
            snapshot.runsByStatus());
        longFamily(out, "agentx_tool_events", "event_type",
            "AgentX tool-call lifecycle events by type.", "gauge",
            snapshot.toolEventsByType());
        longFamily(out, "agentx_approvals", "status",
            "AgentX write-tool approvals by status.", "gauge",
            snapshot.approvalsByStatus());
        longMetric(out, "agentx_sessions", "AgentX sessions.", "gauge", snapshot.sessions());
        longMetric(out, "agentx_run_starts_used_total",
            "Run-start quota usage summed across retained fixed windows.", "counter",
            snapshot.runStartsUsedTotal());
        longMetric(out, "agentx_tokens_used_total",
            "Token quota usage summed across retained fixed windows.", "counter",
            snapshot.tokensUsedTotal());
        decimalFamily(out, "agentx_cost_used_total", "currency",
            "Estimated cost quota usage summed across retained fixed windows by currency.",
            "counter", snapshot.costUsedByCurrency());
        longMetric(out, "agentx_quota_window_rows",
            "Retained quota-window rows in the operational snapshot.", "gauge",
            snapshot.quotaWindowRows());
        longMetric(out, "agentx_oauth_connections",
            "Stored per-user OAuth connection rows.", "gauge",
            snapshot.oauthConnections());
        longMetric(out, "agentx_oauth_state_rows",
            "Stored OAuth authorization-state rows.", "gauge",
            snapshot.oauthStateRows());
        writeTypeAndHelp(out, "agentx_app_info",
            "AgentX application build version.", "gauge");
        out.append("agentx_app_info{version=\"")
            .append(escapeLabelValue(applicationVersion))
            .append("\"} 1\n");
        if (startedAt != null) {
            long uptimeSeconds = Math.max(
                0, Duration.between(startedAt, generatedAt).getSeconds());
            writeTypeAndHelp(out, "agentx_app_started_timestamp_seconds",
                "Unix timestamp when the application instance started.", "gauge");
            out.append("agentx_app_started_timestamp_seconds ")
                .append(BigDecimal.valueOf(startedAt.toEpochMilli(), 3).toPlainString())
                .append('\n');
            writeTypeAndHelp(out, "agentx_app_uptime_seconds",
                "Seconds since the application instance started.", "gauge");
            out.append("agentx_app_uptime_seconds ").append(uptimeSeconds).append('\n');
            Runtime runtime = Runtime.getRuntime();
            long heapUsed = Math.max(0, runtime.totalMemory() - runtime.freeMemory());
            long heapMax = Math.max(0, runtime.maxMemory());
            writeTypeAndHelp(out, "agentx_jvm_heap_used_bytes",
                "JVM heap memory currently in use in bytes.", "gauge");
            out.append("agentx_jvm_heap_used_bytes ").append(heapUsed).append('\n');
            writeTypeAndHelp(out, "agentx_jvm_heap_max_bytes",
                "JVM maximum heap memory in bytes.", "gauge");
            out.append("agentx_jvm_heap_max_bytes ").append(heapMax).append('\n');
            ThreadMXBean threads = ManagementFactory.getThreadMXBean();
            ClassLoadingMXBean classes = ManagementFactory.getClassLoadingMXBean();
            writeTypeAndHelp(out, "agentx_jvm_threads_live",
                "Live JVM thread count.", "gauge");
            out.append("agentx_jvm_threads_live ")
                .append(threads.getThreadCount()).append('\n');
            writeTypeAndHelp(out, "agentx_jvm_threads_peak",
                "Peak JVM thread count since the process started.", "gauge");
            out.append("agentx_jvm_threads_peak ")
                .append(threads.getPeakThreadCount()).append('\n');
            writeTypeAndHelp(out, "agentx_jvm_classes_loaded",
                "Number of classes currently loaded by the JVM.", "gauge");
            out.append("agentx_jvm_classes_loaded ")
                .append(classes.getLoadedClassCount()).append('\n');
            long gcCollections = 0;
            long gcMillis = 0;
            for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
                gcCollections += Math.max(0, gc.getCollectionCount());
                gcMillis += Math.max(0, gc.getCollectionTime());
            }
            writeTypeAndHelp(out, "agentx_jvm_gc_collections_total",
                "JVM garbage collection count summed across collectors.", "counter");
            out.append("agentx_jvm_gc_collections_total ")
                .append(gcCollections).append('\n');
            writeTypeAndHelp(out, "agentx_jvm_gc_collection_seconds_total",
                "JVM garbage collection time in seconds summed across collectors.", "counter");
            out.append("agentx_jvm_gc_collection_seconds_total ")
                .append(BigDecimal.valueOf(gcMillis, 3).toPlainString()).append('\n');
        }
        writeTypeAndHelp(out, "agentx_metrics_generated_timestamp_seconds",
            "Unix timestamp of this metrics snapshot.", "gauge");
        out.append("agentx_metrics_generated_timestamp_seconds ")
            .append(BigDecimal.valueOf(generatedAt.toEpochMilli(), 3).toPlainString())
            .append('\n');
        return out.toString();
    }

    private static void longFamily(
        StringBuilder out,
        String name,
        String label,
        String help,
        String type,
        Map<String, Long> values
    ) {
        writeTypeAndHelp(out, name, help, type);
        for (Map.Entry<String, Long> entry : new TreeMap<>(values).entrySet()) {
            out.append(name).append('{').append(label).append("=\"")
                .append(escapeLabelValue(entry.getKey())).append("\"} ")
                .append(entry.getValue()).append('\n');
        }
    }

    private static void decimalFamily(
        StringBuilder out,
        String name,
        String label,
        String help,
        String type,
        Map<String, BigDecimal> values
    ) {
        writeTypeAndHelp(out, name, help, type);
        for (Map.Entry<String, BigDecimal> entry : new TreeMap<>(values).entrySet()) {
            out.append(name).append('{').append(label).append("=\"")
                .append(escapeLabelValue(entry.getKey())).append("\"} ")
                .append(entry.getValue().toPlainString()).append('\n');
        }
    }

    private static void longMetric(
        StringBuilder out,
        String name,
        String help,
        String type,
        long value
    ) {
        writeTypeAndHelp(out, name, help, type);
        out.append(name).append(' ').append(value).append('\n');
    }

    private static void writeTypeAndHelp(
        StringBuilder out,
        String name,
        String help,
        String type
    ) {
        out.append("# HELP ").append(name).append(' ').append(help).append('\n')
            .append("# TYPE ").append(name).append(' ').append(type).append('\n');
    }

    private static String escapeLabelValue(String value) {
        return value.replace("\\", "\\\\")
            .replace("\n", "\\n")
            .replace("\"", "\\\"");
    }
}
