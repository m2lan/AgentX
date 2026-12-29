package com.agentx.platform.core.console;

import java.time.Duration;
import java.time.Instant;

/**
 * Shared fixed-window login-failure limiter for the console. Implementations
 * must count attempts atomically across service instances without ever
 * persisting the raw username, password, cookie or request headers.
 */
public interface ConsoleLoginRateLimiter {

    int DEFAULT_MAX_FAILURES = 5;
    Duration DEFAULT_WINDOW = Duration.ofMinutes(5);

    /**
     * Atomically counts a login attempt in the current fixed window for the
     * given login kind and normalized username.
     *
     * @return {@code false} when the window quota is exhausted and the caller
     *         must answer {@code 429} without authenticating
     */
    boolean tryRecordAttempt(String kind, String username, Instant now);

    /** Clears the failure bucket after a successful authentication. */
    void clear(String kind, String username);

    /**
     * Bounded removal of expired buckets. Implementations may also call this
     * opportunistically while writing.
     */
    default void deleteExpired(Instant now) {
    }
}
