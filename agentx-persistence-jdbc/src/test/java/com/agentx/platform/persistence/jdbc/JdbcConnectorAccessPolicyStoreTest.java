package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.policy.ConnectorAccessDecision;
import com.agentx.platform.core.policy.ConnectorAccessPolicyDefinition;
import com.agentx.platform.core.policy.ConnectorAccessPolicyState;
import com.agentx.platform.core.policy.ConnectorAccessRule;
import com.agentx.platform.core.policy.ConnectorAccessPolicyVersion;
import com.agentx.platform.core.policy.ConnectorToolAccess;
import com.agentx.platform.core.policy.LayeredConnectorAccessPolicy;
import com.agentx.platform.core.policy.ToolAccessKind;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcConnectorAccessPolicyStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");

    @Test
    void draftPublishAndRollbackAreImmutableAndActiveImmediately() {
        Env env = env();
        ConnectorAccessPolicyDefinition allow = ConnectorAccessPolicyDefinition.allowAll();
        ConnectorAccessPolicyDefinition deny = new ConnectorAccessPolicyDefinition(
            ConnectorAccessDecision.ALLOW,
            List.of(new ConnectorAccessRule(
                "orders_read", ToolAccessKind.READ, ConnectorAccessDecision.DENY,
                Set.of(), Set.of(), Set.of(), Set.of(), Set.of())));
        JdbcConnectorAccessPolicyStore store = env.store();

        ConnectorAccessPolicyState first = store.updateDraft(
            "tenant-a", "workspace-1", 0, allow, NOW, "admin");
        assertEquals(1, first.revision());
        assertEquals(0, first.latestVersion());
        assertEquals(null, first.publishedVersion());
        PlatformException duplicate = assertThrows(PlatformException.class,
            () -> store.updateDraft("tenant-a", "workspace-1", 0, allow, NOW, "admin"));
        assertEquals(PlatformException.Code.CONFLICT, duplicate.code());

        ConnectorAccessPolicyVersion v1 = store.publish(
            "tenant-a", "workspace-1", 1, NOW.plusSeconds(1), "admin");
        assertEquals(1, v1.version());
        assertEquals(1, v1.sourceRevision());
        assertTrue(store.findPublishedDefinition("tenant-a", "workspace-1").isPresent());

        ConnectorAccessPolicyState second = store.updateDraft(
            "tenant-a", "workspace-1", 1, deny, NOW.plusSeconds(2), "admin");
        assertEquals(2, second.revision());
        assertEquals(PlatformException.Code.CONFLICT, assertThrows(PlatformException.class,
            () -> store.publish("tenant-a", "workspace-1", 1, NOW.plusSeconds(3), "admin")).code());
        ConnectorAccessPolicyVersion v2 = store.publish(
            "tenant-a", "workspace-1", 2, NOW.plusSeconds(3), "admin");
        assertEquals(2, v2.version());

        LayeredConnectorAccessPolicy layered = new LayeredConnectorAccessPolicy(
            ConnectorAccessPolicyDefinition.allowAll().toPolicy(),
            (tenant, workspace) -> store.findPublishedDefinition(tenant, workspace)
                .map(ConnectorAccessPolicyDefinition::toPolicy));
        assertFalse(layered.decide(access("orders_read")).equals(ConnectorAccessDecision.ALLOW));
        assertEquals(2, store.versions("tenant-a", "workspace-1").size());

        ConnectorAccessPolicyVersion rolledBack = store.rollback(
            "tenant-a", "workspace-1", 1, 2L, NOW.plusSeconds(4), "admin");
        assertEquals(3, rolledBack.version());
        assertEquals(1, rolledBack.sourceRevision());
        assertEquals(ConnectorAccessDecision.ALLOW,
            store.findPublishedDefinition("tenant-a", "workspace-1")
                .orElseThrow().defaultDecision());
        assertTrue(store.findPublishedDefinition("tenant-a", "workspace-1")
            .orElseThrow().rules().isEmpty());
        assertTrue(layered.decide(access("orders_read")) == ConnectorAccessDecision.ALLOW);
        assertEquals(PlatformException.Code.CONFLICT, assertThrows(PlatformException.class,
            () -> store.rollback(
                "tenant-a", "workspace-1", 2, 2L, NOW.plusSeconds(5), "admin")).code());
        assertEquals(3, store.versions("tenant-a", "workspace-1").size());
    }

    @Test
    void concurrentPublishOnH2CreatesOnlyOneVersion() throws Exception {
        Env env = env();
        env.store().updateDraft(
            "tenant-a", "workspace-1", 0, ConnectorAccessPolicyDefinition.allowAll(),
            NOW, "admin");
        assertOneConcurrentPublishWins(env.store());
    }

    @Test
    void concurrentPublishOnSqliteCreatesOnlyOneVersion(@TempDir Path directory) throws Exception {
        String url = "jdbc:sqlite:" + directory.resolve("policy.db").toAbsolutePath()
            .toString().replace('\\', '/');
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions = new TransactionTemplate(
            new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JdbcConnectorAccessPolicyStore store = new JdbcConnectorAccessPolicyStore(
            jdbc, transactions, JsonMapper.builder().build());
        store.updateDraft(
            "tenant-a", "workspace-1", 0, ConnectorAccessPolicyDefinition.allowAll(),
            NOW, "admin");
        assertOneConcurrentPublishWins(store);
    }

    private static void assertOneConcurrentPublishWins(JdbcConnectorAccessPolicyStore store)
        throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> results = List.of(
                pool.submit(() -> publish(store, ready, start)),
                pool.submit(() -> publish(store, ready, start)));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            int successes = 0;
            int conflicts = 0;
            for (Future<Object> result : results) {
                Object value = result.get(20, TimeUnit.SECONDS);
                if (value instanceof ConnectorAccessPolicyVersion) {
                    successes++;
                } else if (value instanceof PlatformException error
                    && error.code() == PlatformException.Code.CONFLICT) {
                    conflicts++;
                }
            }
            assertEquals(1, successes);
            assertEquals(1, conflicts);
            assertEquals(1, store.versions("tenant-a", "workspace-1").size());
            assertEquals(1, store.findState("tenant-a", "workspace-1")
                .orElseThrow().latestVersion());
        } finally {
            pool.shutdownNow();
        }
    }

    private static Object publish(
        JdbcConnectorAccessPolicyStore store,
        CountDownLatch ready,
        CountDownLatch start
    ) throws Exception {
        ready.countDown();
        start.await();
        try {
            return store.publish(
                "tenant-a", "workspace-1", 1, NOW.plusSeconds(1), "admin");
        } catch (PlatformException error) {
            return error;
        }
    }

    private static ConnectorToolAccess access(String tool) {
        return new ConnectorToolAccess(
            tool, ToolAccessKind.READ, "tenant-a", "workspace-1", "agent-1",
            "alice", Set.of(), "run-1", "sess-1");
    }

    private static Env env() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:policy_" + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        return new Env(new JdbcConnectorAccessPolicyStore(
            jdbc, transactions, JsonMapper.builder().build()));
    }

    private record Env(JdbcConnectorAccessPolicyStore store) {
    }
}
