package com.agentx.platform.core.quota;

import java.math.BigDecimal;
import java.time.Duration;

/**
 * Fixed-window limits applied to each server-resolved principal scope. A zero
 * maximum disables that limit; windows remain valid configuration in that
 * case.
 */
public record RunLimitPolicy(
    long maxRunStarts,
    Duration runStartWindow,
    long maxTokens,
    Duration tokenWindow,
    BigDecimal maxCost,
    Duration costWindow
) {

    public RunLimitPolicy {
        if (maxRunStarts < 0) {
            throw new IllegalArgumentException("agentx.limits.run-starts.max must not be negative");
        }
        if (maxTokens < 0) {
            throw new IllegalArgumentException("agentx.limits.tokens.max must not be negative");
        }
        if (maxCost == null || maxCost.signum() < 0) {
            throw new IllegalArgumentException("agentx.limits.cost.max must not be negative");
        }
        requirePositive(window("agentx.limits.run-starts.window-seconds", runStartWindow));
        requirePositive(window("agentx.limits.tokens.window-hours", tokenWindow));
        requirePositive(window("agentx.limits.cost.window-hours", costWindow));
    }

    /**
     * Compatibility constructor for policies without a monetary cost quota.
     */
    public RunLimitPolicy(
        long maxRunStarts,
        Duration runStartWindow,
        long maxTokens,
        Duration tokenWindow
    ) {
        this(maxRunStarts, runStartWindow, maxTokens, tokenWindow,
            BigDecimal.ZERO, Duration.ofHours(24));
    }

    public static RunLimitPolicy disabled() {
        return new RunLimitPolicy(0, Duration.ofSeconds(60), 0, Duration.ofHours(24));
    }

    public boolean runStartLimitEnabled() {
        return maxRunStarts > 0;
    }

    public boolean tokenQuotaEnabled() {
        return maxTokens > 0;
    }

    public boolean costQuotaEnabled() {
        return maxCost.signum() > 0;
    }

    private static Duration window(String name, Duration value) {
        if (value == null) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        // Also rejects sub-millisecond windows, which would not be aligned by
        // the epoch-millisecond counter table.
        if (value.toMillis() < 1) {
            throw new IllegalArgumentException(name + " must be at least one millisecond");
        }
        return value;
    }

    private static void requirePositive(Duration value) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("Limit windows must be positive");
        }
    }
}
