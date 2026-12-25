package com.agentx.platform.core.quota;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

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

    private final QuotaStore store;
    private final RunLimitPolicy policy;
    private final Clock clock;

    public RunQuotaService(QuotaStore store, RunLimitPolicy policy, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public RunLimitPolicy policy() {
        return policy;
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
        Instant now = clock.instant();
        if (policy.tokenQuotaEnabled()) {
            long windowStart = windowStart(now, policy.tokenWindow().toMillis());
            if (store.tokensUsed(scope, windowStart) >= policy.maxTokens()) {
                throw PlatformException.tooManyRequests("Run token quota exceeded");
            }
        }
        if (policy.runStartLimitEnabled()) {
            long windowStart = windowStart(now, policy.runStartWindow().toMillis());
            if (!store.tryConsumeRunStart(scope, windowStart, policy.maxRunStarts())) {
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
        if (!policy.tokenQuotaEnabled() || tokens <= 0) {
            return false;
        }
        long windowStart = windowStart(
            clock.instant(), policy.tokenWindow().toMillis());
        long used = store.addTokens(scope, windowStart, tokens);
        return used > policy.maxTokens();
    }

    private static long windowStart(Instant instant, long windowMillis) {
        return Math.floorDiv(instant.toEpochMilli(), windowMillis) * windowMillis;
    }
}
