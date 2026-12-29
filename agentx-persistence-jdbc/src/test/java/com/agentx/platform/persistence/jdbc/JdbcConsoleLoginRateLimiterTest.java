package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.console.ConsoleLoginRateLimiter;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcConsoleLoginRateLimiterTest {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");

    @Test
    void h2SharesFailureWindowAcrossInstances() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:login_limit_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        verifySharedWindow(dataSource);
    }

    @Test
    void sqliteSharesFailureWindowAcrossInstances(@TempDir Path directory) {
        String url = "jdbc:sqlite:" + directory.resolve("login-limit.db").toAbsolutePath()
            .toString().replace('\\', '/');
        verifySharedWindow(new DriverManagerDataSource(url));
    }

    private void verifySharedWindow(DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();

        JdbcConsoleLoginRateLimiter first = new JdbcConsoleLoginRateLimiter(jdbc);
        JdbcConsoleLoginRateLimiter second = new JdbcConsoleLoginRateLimiter(jdbc);
        for (int attempt = 1; attempt <= ConsoleLoginRateLimiter.DEFAULT_MAX_FAILURES; attempt++) {
            JdbcConsoleLoginRateLimiter limiter = attempt % 2 == 1 ? first : second;
            assertTrue(limiter.tryRecordAttempt("admin", "Pilot.Admin", NOW),
                "attempt " + attempt + " must be allowed");
        }
        assertFalse(second.tryRecordAttempt("admin", "pilot.admin", NOW),
            "the sixth attempt in the window must be limited across instances");

        assertEquals(1, count(jdbc));
        String bucketKey = jdbc.queryForObject(
            "SELECT bucket_key FROM agentx_console_login_rate_limit", String.class);
        assertTrue(bucketKey.matches("[0-9a-f]{64}"), "bucket key must be a SHA-256 hex digest");
        assertFalse(bucketKey.toLowerCase().contains("pilot"));
        assertFalse(bucketKey.contains("admin"));
        assertTrue(jdbc.queryForObject(
            "SELECT failure_count FROM agentx_console_login_rate_limit", Integer.class) >= 6);

        // A successful login clears only its own bucket.
        first.clear("admin", "PILOT.ADMIN");
        assertEquals(0, count(jdbc));

        // The admin and approver namespaces remain independent.
        assertTrue(first.tryRecordAttempt("approver", "pilot.admin", NOW));
        assertTrue(second.tryRecordAttempt("admin", "pilot.admin", NOW));
        assertEquals(2, count(jdbc));

        // The next fixed window starts from zero; expired buckets are bounded-deleted.
        Instant nextWindow = NOW.plus(6, ChronoUnit.MINUTES);
        assertTrue(first.tryRecordAttempt("admin", "pilot.admin", nextWindow));
        first.deleteExpired(nextWindow);
        assertEquals(1, count(jdbc), "only the current-window bucket must survive the bounded purge");
        first.deleteExpired(nextWindow.plus(10, ChronoUnit.MINUTES));
        assertEquals(0, count(jdbc), "expired buckets must be removed");
    }

    private static int count(JdbcTemplate jdbc) {
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_console_login_rate_limit", Integer.class);
        return count == null ? 0 : count;
    }
}
