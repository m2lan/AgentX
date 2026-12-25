package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.quota.QuotaScope;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcQuotaStoreTest {

    private JdbcQuotaStore store;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:quota_" + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        store = new JdbcQuotaStore(jdbc);
    }

    @Test
    void runStartCountersAreAtomicPerScopeAndWindow() throws Exception {
        QuotaScope alice = scope("alice");
        QuotaScope bob = scope("bob");
        QuotaScope carol = scope("carol");
        assertEquals(0, store.runStartsUsed(alice, 1_000));
        assertTrue(store.tryConsumeRunStart(alice, 1_000, 2));
        assertTrue(store.tryConsumeRunStart(alice, 1_000, 2));
        assertEquals(2, store.runStartsUsed(alice, 1_000));
        assertFalse(store.tryConsumeRunStart(alice, 1_000, 2));
        assertEquals(2, store.runStartsUsed(alice, 1_000));
        assertTrue(store.tryConsumeRunStart(bob, 1_000, 2), "another user is another scope");
        assertEquals(1, store.runStartsUsed(bob, 1_000));
        assertTrue(store.tryConsumeRunStart(alice, 61_000, 2), "a new window resets the count");
        assertEquals(1, store.runStartsUsed(alice, 61_000));

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Boolean>> attempts = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                attempts.add(pool.submit(() -> {
                    ready.countDown();
                    go.await(5, TimeUnit.SECONDS);
                    return store.tryConsumeRunStart(carol, 5_000, 5);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            int accepted = 0;
            for (Future<Boolean> attempt : attempts) {
                if (attempt.get(10, TimeUnit.SECONDS)) {
                    accepted++;
                }
            }
            assertEquals(5, accepted, "exactly max run starts may win concurrently");
            assertFalse(store.tryConsumeRunStart(carol, 5_000, 5));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void tokenCountersAccumulateWithoutLostUpdatesOrScopeLeakage() throws Exception {
        QuotaScope alice = scope("alice");
        QuotaScope bob = scope("bob");
        assertEquals(0, store.tokensUsed(alice, 1_000));
        assertEquals(10, store.addTokens(alice, 1_000, 10));
        assertEquals(25, store.addTokens(alice, 1_000, 15));
        assertEquals(25, store.tokensUsed(alice, 1_000));
        assertEquals(0, store.tokensUsed(alice, 61_000));
        assertEquals(0, store.tokensUsed(bob, 1_000));
        assertEquals(25, store.addTokens(alice, 1_000, 0));
        assertEquals(25, store.tokensUsed(alice, 1_000));

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Long>> additions = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                additions.add(pool.submit(() -> {
                    ready.countDown();
                    go.await(5, TimeUnit.SECONDS);
                    return store.addTokens(bob, 7_000, 3);
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            for (Future<Long> addition : additions) {
                addition.get(10, TimeUnit.SECONDS);
            }
            assertEquals(threads * 3L, store.tokensUsed(bob, 7_000),
                "all concurrent provider usage increments must be retained");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void costCountersAccumulatePerCurrencyScopeAndWindowWithoutLostUpdates() throws Exception {
        QuotaScope alice = scope("alice");
        QuotaScope bob = scope("bob");
        assertAmount("0", store.costUsed(alice, 1_000, "USD"));
        assertAmount("0.75", store.addCost(alice, 1_000, "USD", new BigDecimal("0.75")));
        assertAmount("1.50", store.addCost(alice, 1_000, "USD", new BigDecimal("0.75")));
        assertAmount("1.50", store.costUsed(alice, 1_000, "USD"));
        assertAmount("1.50", store.addCost(alice, 1_000, "USD", BigDecimal.ZERO));
        assertAmount("0", store.costUsed(alice, 1_000, "CNY"));
        assertAmount("0", store.costUsed(alice, 61_000, "USD"));
        assertAmount("0", store.costUsed(bob, 1_000, "USD"));
        assertAmount("0.10", store.addCost(alice, 1_000, "CNY", new BigDecimal("0.10")));

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<BigDecimal>> additions = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                additions.add(pool.submit(() -> {
                    ready.countDown();
                    go.await(5, TimeUnit.SECONDS);
                    return store.addCost(bob, 7_000, "USD", new BigDecimal("0.01"));
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            for (Future<BigDecimal> addition : additions) {
                addition.get(10, TimeUnit.SECONDS);
            }
            assertAmount("0.08", store.costUsed(bob, 7_000, "USD"));
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertAmount(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual),
            "expected " + expected + " but was " + actual);
    }

    private static QuotaScope scope(String user) {
        return new QuotaScope("tenant-a", "workspace-1", "agent-1", user);
    }
}
