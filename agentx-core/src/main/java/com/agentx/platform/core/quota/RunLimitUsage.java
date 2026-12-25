package com.agentx.platform.core.quota;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Read-only snapshot of one principal's current fixed-window quotas. A limit
 * of zero means that quota is disabled; the window bounds and consumed values
 * are still reported for observability.
 */
public record RunLimitUsage(
    long runStartLimit,
    long runStartUsed,
    Instant runStartWindowStart,
    Instant runStartWindowEnd,
    long tokenLimit,
    long tokenUsed,
    Instant tokenWindowStart,
    Instant tokenWindowEnd,
    String costCurrency,
    BigDecimal costLimit,
    BigDecimal costUsed,
    Instant costWindowStart,
    Instant costWindowEnd
) {
}
