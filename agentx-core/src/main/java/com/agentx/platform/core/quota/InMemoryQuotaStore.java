package com.agentx.platform.core.quota;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Non-durable test/dev implementation of {@link QuotaStore}. Production uses
 * the JDBC adapter so counters survive restarts and are shared by replicas.
 */
public final class InMemoryQuotaStore implements QuotaStore {

    private static final String RUN_START = "run-start";
    private static final String TOKENS = "tokens";

    private final Map<Key, AtomicLong> counters = new ConcurrentHashMap<>();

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

    private record Key(QuotaScope scope, String kind, long windowStart) {

        private Key {
            Objects.requireNonNull(scope, "scope");
        }
    }
}
