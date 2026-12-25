package com.agentx.platform.protocol;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Current caller's quota usage for the epoch-aligned windows containing now.
 * Limit zero means disabled. The snapshot only covers the authenticated
 * principal and contains no identifiers or token material.
 */
public record RunLimitUsageView(
    WindowLimit runStarts,
    WindowLimit tokens,
    CostLimit cost
) {

    public record WindowLimit(
        long limit,
        long used,
        Instant windowStart,
        Instant windowEnd
    ) {
    }

    public record CostLimit(
        String currency,
        BigDecimal limit,
        BigDecimal used,
        Instant windowStart,
        Instant windowEnd
    ) {
    }
}
