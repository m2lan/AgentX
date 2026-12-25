package com.agentx.platform.core.metrics;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Cross-tenant, read-only operational counts for an admin-key metrics
 * endpoint. It contains no user identifiers or event content.
 */
public record RuntimeMetricsSnapshot(
    Map<String, Long> runsByStatus,
    Map<String, Long> toolEventsByType,
    Map<String, Long> approvalsByStatus,
    long sessions,
    long runStartsUsedTotal,
    long tokensUsedTotal,
    Map<String, BigDecimal> costUsedByCurrency,
    long quotaWindowRows,
    long oauthConnections,
    long oauthStateRows
) {

    public RuntimeMetricsSnapshot {
        runsByStatus = immutable(runsByStatus);
        toolEventsByType = immutable(toolEventsByType);
        approvalsByStatus = immutable(approvalsByStatus);
        costUsedByCurrency = immutable(costUsedByCurrency);
    }

    private static <V> Map<String, V> immutable(Map<String, V> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
}
