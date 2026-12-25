package com.agentx.platform.core.quota;

import java.math.BigDecimal;

/**
 * Durable fixed-window counters for principal-scoped run limits.
 *
 * <p>The caller supplies the server-resolved scope and the aligned window
 * start. Implementations must make each increment atomic across application
 * instances; the scope is authority and must not be widened by the counter
 * key.</p>
 */
public interface QuotaStore {

    /**
     * Atomically consumes one start in the window if fewer than {@code max}
     * starts have been consumed. Returns {@code false} when the window is full.
     */
    boolean tryConsumeRunStart(QuotaScope scope, long windowStart, long max);

    /**
     * Returns the run-start count consumed for the scope in this window, or 0
     * when the window has no row yet.
     */
    long runStartsUsed(QuotaScope scope, long windowStart);

    /**
     * Returns the token count accumulated for the scope in this window, or 0
     * when the window has no row yet.
     */
    long tokensUsed(QuotaScope scope, long windowStart);

    /**
     * Atomically adds a non-negative token count to the window and returns the
     * new total (including the added count).
     */
    long addTokens(QuotaScope scope, long windowStart, long tokens);

    /**
     * Returns the estimated cost accumulated for the scope, currency and
     * window, or zero when no row exists.
     */
    BigDecimal costUsed(QuotaScope scope, long windowStart, String currency);

    /**
     * Atomically adds a non-negative estimated cost and returns the new total.
     */
    BigDecimal addCost(
        QuotaScope scope,
        long windowStart,
        String currency,
        BigDecimal cost
    );
}
