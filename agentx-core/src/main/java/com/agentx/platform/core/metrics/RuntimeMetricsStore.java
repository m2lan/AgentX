package com.agentx.platform.core.metrics;

/**
 * Read-only database aggregation port for the admin-key operational snapshot.
 */
@FunctionalInterface
public interface RuntimeMetricsStore {

    RuntimeMetricsSnapshot snapshot();
}
