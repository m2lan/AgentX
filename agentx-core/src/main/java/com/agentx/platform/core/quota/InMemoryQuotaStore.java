package com.agentx.platform.core.quota;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.math.BigDecimal;

/**
 * Non-durable test/dev implementation of {@link QuotaStore}. Production uses
 * the JDBC adapter so counters survive restarts and are shared by replicas.
 */
public final class InMemoryQuotaStore implements QuotaStore {

    private static final String RUN_START = "run-start";
    private static final String TOKENS = "tokens";

    private final Map<Key, AtomicLong> counters = new ConcurrentHashMap<>();
    private final Map<Key, AtomicReference<BigDecimal>> costs = new ConcurrentHashMap<>();

    @Override
    public boolean tryConsumeRunStart(QuotaScope scope, long windowStart, long max) {
        AtomicLong counter = counters.computeIfAbsent(
            new Key(scope, RUN_START, windowStart), ignored -> new AtomicLong());
        while (true) {
            long current = counter.get();
            if (current >= max) {
                return false;
            }
            if (counter.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    @Override
    public long runStartsUsed(QuotaScope scope, long windowStart) {
        AtomicLong counter = counters.get(new Key(scope, RUN_START, windowStart));
        return counter == null ? 0 : counter.get();
    }

    @Override
    public long tokensUsed(QuotaScope scope, long windowStart) {
        AtomicLong counter = counters.get(new Key(scope, TOKENS, windowStart));
        return counter == null ? 0 : counter.get();
    }

    @Override
    public long addTokens(QuotaScope scope, long windowStart, long tokens) {
        if (tokens < 0) {
            throw new IllegalArgumentException("tokens must not be negative");
        }
        AtomicLong counter = counters.computeIfAbsent(
            new Key(scope, TOKENS, windowStart), ignored -> new AtomicLong());
        return counter.addAndGet(tokens);
    }

    @Override
    public BigDecimal costUsed(QuotaScope scope, long windowStart, String currency) {
        AtomicReference<BigDecimal> cost = costs.get(costKey(scope, currency, windowStart));
        return cost == null ? BigDecimal.ZERO : cost.get();
    }

    @Override
    public BigDecimal addCost(
        QuotaScope scope,
        long windowStart,
        String currency,
        BigDecimal cost
    ) {
        if (cost == null || cost.signum() < 0) {
            throw new IllegalArgumentException("cost must not be negative");
        }
        AtomicReference<BigDecimal> total = costs.computeIfAbsent(
            costKey(scope, currency, windowStart), ignored -> new AtomicReference<>(BigDecimal.ZERO));
        return total.updateAndGet(current -> current.add(cost));
    }

    private static Key costKey(QuotaScope scope, String currency, long windowStart) {
        return new Key(scope, "cost:" + currency, windowStart);
    }

    private record Key(QuotaScope scope, String kind, long windowStart) {

        private Key {
            Objects.requireNonNull(scope, "scope");
        }
    }
}
