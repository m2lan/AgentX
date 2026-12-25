package com.agentx.platform.protocol;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/**
 * Admin-key-only, point-in-time operational snapshot. Contains aggregate
 * counts/sums, never event rows, tool arguments/results or user identifiers.
 */
public record RuntimeMetricsView(
    Map<String, Long> runsByStatus,
    Map<String, Long> toolEventsByType,
    Map<String, Long> approvalsByStatus,
    long sessions,
    long runStartsUsedTotal,
    long tokensUsedTotal,
    Map<String, BigDecimal> costUsedByCurrency,
    long quotaWindowRows,
    long oauthConnections,
    long oauthStateRows,
    Instant generatedAt
) {
}
