package com.agentx.platform.core.quota;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Applies the configured fixed-window run-start rate limit and token quota to
 * one server-resolved principal scope.
 *
 * <p>Limits are evaluated at run start and token quota is also checked after
 * each recorded {@code model.usage} event. Usage up to the configured maximum
 * is allowed; exceeding it fails the current run with a fixed error. Quota
 * windows are aligned to the epoch and are not sliding windows.</p>
 */
public final class RunQuotaService {

    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

    private final QuotaStore store;
    private final RunLimitPolicy policy;
    private final List<QuotaLimitOverride> overrides;
    private final Clock clock;
    private final String costCurrency;

    public RunQuotaService(QuotaStore store, RunLimitPolicy policy, Clock clock) {
        this(store, policy, clock, "USD");
    }

    public RunQuotaService(
        QuotaStore store,
        RunLimitPolicy policy,
        Clock clock,
        String costCurrency
    ) {
        this(store, policy, clock, costCurrency, List.of());
    }

    public RunQuotaService(
        QuotaStore store,
        RunLimitPolicy policy,
        Clock clock,
        String costCurrency,
        List<QuotaLimitOverride> overrides
    ) {
        this.store = Objects.requireNonNull(store, "store");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (costCurrency == null) {
            throw new IllegalArgumentException("costCurrency must not be null");
        }
        String normalized = costCurrency.trim().toUpperCase(Locale.ROOT);
        if (!CURRENCY.matcher(normalized).matches()) {
            throw new IllegalArgumentException("costCurrency must be a 3-letter code");
        }
        this.costCurrency = normalized;
        List<QuotaLimitOverride> ordered = new ArrayList<>();
        for (QuotaLimitOverride override : Objects.requireNonNull(overrides, "overrides")) {
            ordered.add(Objects.requireNonNull(override, "override"));
        }
        // More specific matches win; equal specificity keeps configured order.
        ordered.sort(Comparator.comparingInt(QuotaLimitOverride::specificity).reversed());
        this.overrides = List.copyOf(ordered);
    }

    public RunLimitPolicy policy() {
        return policy;
    }

    /**
     * Returns the caller's current window usage without consuming a counter.
     */
    public RunLimitUsage currentUsage(Principal actor) {
        Objects.requireNonNull(actor, "actor");
        QuotaScope scope = QuotaScope.of(actor);
        RunLimitPolicy effective = effectivePolicy(scope);
        Instant now = clock.instant();
        long runStartWindowMillis = effective.runStartWindow().toMillis();
        long tokenWindowMillis = effective.tokenWindow().toMillis();
        long costWindowMillis = effective.costWindow().toMillis();
        long runStartWindow = windowStart(now, runStartWindowMillis);
        long tokenWindow = windowStart(now, tokenWindowMillis);
        long costWindow = windowStart(now, costWindowMillis);
        return new RunLimitUsage(
            effective.maxRunStarts(),
            store.runStartsUsed(scope, runStartWindow),
            Instant.ofEpochMilli(runStartWindow),
            Instant.ofEpochMilli(runStartWindow + runStartWindowMillis),
            effective.maxTokens(),
            store.tokensUsed(scope, tokenWindow),
            Instant.ofEpochMilli(tokenWindow),
            Instant.ofEpochMilli(tokenWindow + tokenWindowMillis),
            costCurrency,
            effective.maxCost(),
            store.costUsed(scope, costWindow, costCurrency),
            Instant.ofEpochMilli(costWindow),
            Instant.ofEpochMilli(costWindow + costWindowMillis)
        );
    }

    /**
     * Checks the run-start rate limit and the current token quota. Throws a
     * {@code TOO_MANY_REQUESTS} platform error without creating a run when a
     * limit is reached. The token quota is checked before a rate-limit start
     * is consumed, so a request rejected by an exhausted token quota does not
     * also spend a rate slot. Rate-limit starts count every request that
     * reaches the check, including the final one that is rejected.
     */
    public void checkRunStart(Principal actor) {
        Objects.requireNonNull(actor, "actor");
        QuotaScope scope = QuotaScope.of(actor);
        RunLimitPolicy effective = effectivePolicy(scope);
        Instant now = clock.instant();
        if (effective.tokenQuotaEnabled()) {
            long windowStart = windowStart(now, effective.tokenWindow().toMillis());
            if (store.tokensUsed(scope, windowStart) >= effective.maxTokens()) {
                throw PlatformException.tooManyRequests("Run token quota exceeded");
            }
        }
        if (effective.costQuotaEnabled()) {
            long windowStart = windowStart(now, effective.costWindow().toMillis());
            if (store.costUsed(scope, windowStart, costCurrency)
                .compareTo(effective.maxCost()) >= 0) {
                throw PlatformException.tooManyRequests("Run cost quota exceeded");
            }
        }
        if (effective.runStartLimitEnabled()) {
            long windowStart = windowStart(now, effective.runStartWindow().toMillis());
            if (!store.tryConsumeRunStart(scope, windowStart, effective.maxRunStarts())) {
                throw PlatformException.tooManyRequests("Run rate limit exceeded");
            }
        }
    }

    /**
     * Records tokens reported by a provider for the run's principal scope.
     *
     * @return true when the cumulative token count now exceeds the configured
     *     maximum and the current run must fail
     */
    public boolean recordTokens(QuotaScope scope, long tokens) {
        Objects.requireNonNull(scope, "scope");
        RunLimitPolicy effective = effectivePolicy(scope);
        if (!effective.tokenQuotaEnabled() || tokens <= 0) {
            return false;
        }
        long windowStart = windowStart(
            clock.instant(), effective.tokenWindow().toMillis());
        long used = store.addTokens(scope, windowStart, tokens);
        return used > effective.maxTokens();
    }

    /**
     * Records the estimated cost of one model call for the run's principal
     * scope and current cost window.
     *
     * @return true when the cumulative estimated cost now exceeds the
     *     configured maximum and the current run must fail
     */
    public boolean recordCost(QuotaScope scope, BigDecimal cost) {
        Objects.requireNonNull(scope, "scope");
        RunLimitPolicy effective = effectivePolicy(scope);
        if (!effective.costQuotaEnabled() || cost == null || cost.signum() <= 0) {
            return false;
        }
        long windowStart = windowStart(clock.instant(), effective.costWindow().toMillis());
        BigDecimal used = store.addCost(scope, windowStart, costCurrency, cost);
        return used.compareTo(effective.maxCost()) > 0;
    }

    private RunLimitPolicy effectivePolicy(QuotaScope scope) {
        for (QuotaLimitOverride override : overrides) {
            if (override.matches(scope)) {
                return override.applyTo(policy);
            }
        }
        return policy;
    }

    private static long windowStart(Instant instant, long windowMillis) {
        return Math.floorDiv(instant.toEpochMilli(), windowMillis) * windowMillis;
    }
}
