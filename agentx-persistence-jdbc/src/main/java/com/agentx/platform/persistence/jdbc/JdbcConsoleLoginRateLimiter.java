package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.console.ConsoleLoginRateLimiter;
import com.agentx.platform.core.console.InMemoryConsoleLoginRateLimiter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cross-instance fixed-window console login limiter backed by
 * {@code agentx_console_login_rate_limit} (V21).
 *
 * <p>The bucket key is a SHA-256 digest of the login kind and the normalized
 * username; raw usernames, password values, cookies and request headers are never
 * stored. Counting is done with a conditional {@code UPDATE} followed by an
 * {@code INSERT} / retry-{@code UPDATE} race path, so no
 * {@code SELECT ... FOR UPDATE} is required and SQLite, H2 and PostgreSQL all
 * share the same code.</p>
 */
public final class JdbcConsoleLoginRateLimiter implements ConsoleLoginRateLimiter {

    private static final int MAX_PURGE_BATCH = 50;
    private static final int PURGE_EVERY_N_ATTEMPTS = 16;

    private final JdbcTemplate jdbc;
    private final int maxFailures;
    private final long windowMillis;
    private final AtomicLong attempts = new AtomicLong();

    public JdbcConsoleLoginRateLimiter(JdbcTemplate jdbc) {
        this(jdbc, DEFAULT_MAX_FAILURES, DEFAULT_WINDOW.toMillis());
    }

    public JdbcConsoleLoginRateLimiter(JdbcTemplate jdbc, int maxFailures, long windowMillis) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        if (maxFailures < 1 || windowMillis < 1) {
            throw new IllegalArgumentException("maxFailures and windowMillis must be positive");
        }
        this.maxFailures = maxFailures;
        this.windowMillis = windowMillis;
    }

    @Override
    public boolean tryRecordAttempt(String kind, String username, Instant now) {
        Objects.requireNonNull(now, "now");
        if (attempts.incrementAndGet() % PURGE_EVERY_N_ATTEMPTS == 0) {
            deleteExpired(now);
        }
        String bucketKey = InMemoryConsoleLoginRateLimiter.bucketKey(kind, username);
        long windowStart = InMemoryConsoleLoginRateLimiter.windowStart(now, windowMillis);
        long expiresAt = windowStart + windowMillis;
        int updated = jdbc.update(
            """
                UPDATE agentx_console_login_rate_limit
                SET failure_count = failure_count + 1
                WHERE bucket_key = ? AND window_start_ms = ?
                """,
            bucketKey, windowStart);
        if (updated == 0) {
            try {
                jdbc.update(
                    """
                        INSERT INTO agentx_console_login_rate_limit
                            (bucket_key, window_start_ms, failure_count, expires_at)
                        VALUES (?, ?, ?, ?)
                        """,
                    bucketKey, windowStart, 1, expiresAt);
                return 1 <= maxFailures;
            } catch (DataIntegrityViolationException race) {
                int retried = jdbc.update(
                    """
                        UPDATE agentx_console_login_rate_limit
                        SET failure_count = failure_count + 1
                        WHERE bucket_key = ? AND window_start_ms = ?
                        """,
                    bucketKey, windowStart);
                if (retried == 0) {
                    throw new IllegalStateException(
                        "Console login rate-limit bucket disappeared during a concurrent write", race);
                }
            }
        }
        Integer failures = jdbc.query(
            """
                SELECT failure_count FROM agentx_console_login_rate_limit
                WHERE bucket_key = ? AND window_start_ms = ?
                """,
            (resultSet, rowNumber) -> resultSet.getInt(1),
            bucketKey, windowStart).stream().findFirst().orElse(null);
        return failures == null || failures <= maxFailures;
    }

    @Override
    public void clear(String kind, String username) {
        jdbc.update(
            "DELETE FROM agentx_console_login_rate_limit WHERE bucket_key = ?",
            InMemoryConsoleLoginRateLimiter.bucketKey(kind, username));
    }

    @Override
    public void deleteExpired(Instant now) {
        long nowMillis = Objects.requireNonNull(now, "now").toEpochMilli();
        List<ExpiredBucket> expired = jdbc.query(
            """
                SELECT bucket_key, window_start_ms FROM agentx_console_login_rate_limit
                WHERE expires_at <= ?
                ORDER BY expires_at, bucket_key, window_start_ms
                LIMIT ?
                """,
            (resultSet, rowNumber) -> new ExpiredBucket(
                resultSet.getString(1), resultSet.getLong(2)),
            nowMillis, MAX_PURGE_BATCH);
        for (ExpiredBucket bucket : expired) {
            jdbc.update(
                """
                    DELETE FROM agentx_console_login_rate_limit
                    WHERE bucket_key = ? AND window_start_ms = ? AND expires_at <= ?
                    """,
                bucket.bucketKey(), bucket.windowStartMs(), nowMillis);
        }
    }

    private record ExpiredBucket(String bucketKey, long windowStartMs) {
    }
}
