package com.agentx.platform.core.console;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Single-instance fallback for the shared login limiter. Production uses the
 * JDBC limiter (V21) so every replica observes the same failure windows; this
 * implementation exists for in-memory wiring and unit tests.
 */
public final class InMemoryConsoleLoginRateLimiter implements ConsoleLoginRateLimiter {

    private static final int MAX_BUCKETS = 1024;

    private final int maxFailures;
    private final long windowMillis;
    private final Map<String, Window> buckets = new ConcurrentHashMap<>();

    public InMemoryConsoleLoginRateLimiter() {
        this(DEFAULT_MAX_FAILURES, DEFAULT_WINDOW.toMillis());
    }

    public InMemoryConsoleLoginRateLimiter(int maxFailures, long windowMillis) {
        if (maxFailures < 1 || windowMillis < 1) {
            throw new IllegalArgumentException("maxFailures and windowMillis must be positive");
        }
        this.maxFailures = maxFailures;
        this.windowMillis = windowMillis;
    }

    @Override
    public boolean tryRecordAttempt(String kind, String username, Instant now) {
        deleteExpired(now);
        long windowStart = windowStart(now);
        String key = bucketKey(kind, username);
        if (!buckets.containsKey(key) && buckets.size() >= MAX_BUCKETS) {
            deleteExpired(now);
            if (buckets.size() >= MAX_BUCKETS) {
                buckets.entrySet().stream()
                    .min((left, right) -> Long.compare(left.getValue().expiresAt, right.getValue().expiresAt))
                    .map(Map.Entry::getKey)
                    .ifPresent(buckets::remove);
            }
        }
        Window updated = buckets.compute(key, (ignored, existing) -> {
            if (existing == null || existing.windowStart != windowStart) {
                return new Window(windowStart, 1, windowStart + windowMillis);
            }
            return new Window(existing.windowStart, existing.failures + 1, existing.expiresAt);
        });
        return updated.failures <= maxFailures;
    }

    @Override
    public void clear(String kind, String username) {
        buckets.remove(bucketKey(kind, username));
    }

    @Override
    public void deleteExpired(Instant now) {
        long nowMillis = now.toEpochMilli();
        buckets.entrySet().removeIf(entry -> entry.getValue().expiresAt <= nowMillis);
    }

    /** Exposed for tests: the bucket key never contains the raw username. */
    public static String bucketKey(String kind, String username) {
        String normalized = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() > 64) {
            normalized = normalized.substring(0, 64);
        }
        String material = (kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT))
            + "\n" + normalized;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(material.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public static long windowStart(Instant now, long windowMillis) {
        return Math.floorDiv(now.toEpochMilli(), windowMillis) * windowMillis;
    }

    private long windowStart(Instant now) {
        return windowStart(now, windowMillis);
    }

    private record Window(long windowStart, int failures, long expiresAt) {
    }
}
