package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.console.OidcAuthState;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcOidcAuthStateStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-30T08:00:00Z");
    private static final String REDIRECT_URI =
        "https://console.example.test/console/api/auth/oidc/callback";

    @Test
    void h2ConsumesOnceRejectsExpiredAndPurgesBounded() {
        verifyStore(newH2());
    }

    @Test
    void sqliteConsumesOnceRejectsExpiredAndPurgesBounded(@TempDir Path directory) {
        verifyStore(sqlite(directory));
    }

    private void verifyStore(DataSource dataSource) {
        migrate(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        JdbcOidcAuthStateStore store = new JdbcOidcAuthStateStore(jdbc);

        String rawState = "raw-state-" + UUID.randomUUID();
        String rawBinding = "raw-binding-" + UUID.randomUUID();
        OidcAuthState state = state(rawState, rawBinding, NOW.plusSeconds(300));
        store.save(state, NOW, 1024);

        List<String> columns = jdbc.queryForList(
            "SELECT * FROM agentx_oidc_auth_state").get(0).keySet().stream()
            .map(String::toLowerCase).sorted().toList();
        assertEquals(
            List.of("browser_binding_sha256", "code_verifier", "expires_at", "nonce",
                "redirect_uri", "state_sha256"),
            columns,
            "the state table must contain only the V23 metadata columns");
        String rawRows = jdbc.queryForList("SELECT * FROM agentx_oidc_auth_state").toString();
        assertFalse(rawRows.contains(rawState), "plaintext state must never be stored");
        assertFalse(rawRows.contains(rawBinding), "plaintext browser binding must never be stored");
        assertEquals(sha256(rawState),
            jdbc.queryForObject("SELECT state_sha256 FROM agentx_oidc_auth_state", String.class));
        assertEquals(sha256(rawBinding), jdbc.queryForObject(
            "SELECT browser_binding_sha256 FROM agentx_oidc_auth_state", String.class));
        assertEquals(NOW.plusSeconds(300).toEpochMilli(), jdbc.queryForObject(
            "SELECT expires_at FROM agentx_oidc_auth_state", Long.class));

        assertEquals(1, concurrentConsumeWinners(store, state.stateSha256()));
        assertEquals(0, count(jdbc), "the winning consumer must remove the row");
        assertTrue(store.consume(state.stateSha256(), NOW).isEmpty(),
            "a consumed state can never be consumed again");

        OidcAuthState expired =
            state("expired-" + UUID.randomUUID(), "binding-" + UUID.randomUUID(), NOW.minusSeconds(1));
        store.save(expired, NOW.minusSeconds(301), 1024);
        assertTrue(store.consume(expired.stateSha256(), NOW).isEmpty(),
            "expired state must be rejected");
        assertEquals(0, count(jdbc), "the expired row must be removed on consumption");

        OidcAuthState active =
            state("active-" + UUID.randomUUID(), "binding-" + UUID.randomUUID(), NOW.plusSeconds(300));
        store.save(active, NOW, 100);
        assertFalse(store.cancel(active.stateSha256(), sha256("wrong-binding"), NOW));
        assertEquals(1, count(jdbc), "a wrong binding must not cancel the pending transaction");
        assertTrue(store.cancel(active.stateSha256(), active.browserBindingSha256(), NOW));
        assertEquals(0, count(jdbc));

        JdbcOidcAuthStateStore bounded = new JdbcOidcAuthStateStore(jdbc, 2);
        for (int index = 0; index < 5; index++) {
            bounded.save(
                state("old-" + index + "-" + UUID.randomUUID(),
                    "binding-" + UUID.randomUUID(), NOW.minusSeconds(60)),
                NOW.minusSeconds(360), 100);
        }
        OidcAuthState live = state("live-" + UUID.randomUUID(),
            "binding-" + UUID.randomUUID(), NOW.plusSeconds(300));
        bounded.save(live, NOW, 100);
        assertEquals(6, count(jdbc));

        assertEquals(2, bounded.deleteExpired(NOW),
            "one cleanup call must remove at most one bounded batch");
        assertEquals(4, count(jdbc));
        assertEquals(2, bounded.deleteExpired(NOW));
        assertEquals(2, count(jdbc));
        assertEquals(1, bounded.deleteExpired(NOW));
        assertEquals(1, count(jdbc), "the live row must survive expired cleanup");
        assertTrue(bounded.consume(live.stateSha256(), NOW).isPresent());
        assertEquals(0, count(jdbc));
    }

    private static int concurrentConsumeWinners(
        JdbcOidcAuthStateStore store,
        String stateSha256
    ) {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Optional<OidcAuthState>>> results = new ArrayList<>();
            for (int index = 0; index < threads; index++) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    if (!go.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("timed out waiting to start concurrent consumes");
                    }
                    return store.consume(stateSha256, NOW);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            int winners = 0;
            for (Future<Optional<OidcAuthState>> result : results) {
                if (result.get(20, TimeUnit.SECONDS).isPresent()) {
                    winners++;
                }
            }
            return winners;
        } catch (Exception failure) {
            throw new AssertionError("concurrent consumption failed", failure);
        } finally {
            pool.shutdownNow();
        }
    }

    private static OidcAuthState state(String rawState, String rawBinding, Instant expiresAt) {
        return new OidcAuthState(
            sha256(rawState),
            "nonce-" + UUID.randomUUID(),
            "verifier-" + UUID.randomUUID(),
            REDIRECT_URI,
            sha256(rawBinding),
            expiresAt
        );
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private static int count(JdbcTemplate jdbc) {
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_oidc_auth_state", Integer.class);
        return count == null ? 0 : count;
    }

    private static DataSource newH2() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:oidc_state_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private static DataSource sqlite(Path directory) {
        String url = "jdbc:sqlite:" + directory.resolve("oidc-state.db").toAbsolutePath()
            .toString().replace('\\', '/');
        return new DriverManagerDataSource(url);
    }

    private static void migrate(DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        new JdbcSchemaMigrator(
            dataSource,
            jdbc,
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)),
            Clock.systemUTC()
        ).migrate();
    }
}
