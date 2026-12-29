package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.agent.AgentDefinitionStore;
import com.agentx.platform.core.agent.AgentDraft;
import com.agentx.platform.core.agent.AgentDraftInput;
import com.agentx.platform.core.agent.AgentRecord;
import com.agentx.platform.core.agent.AgentStatus;
import com.agentx.platform.core.agent.AgentVersion;
import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcAgentDefinitionStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");

    @Test
    void archiveAndRestoreKeepHistoryAndAreIdempotent() {
        DriverManagerDataSource dataSource = h2("agent_store_lifecycle");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        migrate(dataSource, jdbc);
        JdbcAgentDefinitionStore store = store(jdbc, dataSource);
        store.create(initial());
        AgentVersion published = store.publish(
            "tenant-a", "workspace-1", "agent-a", 1, NOW.plusSeconds(2), "publisher");

        AgentRecord archived = store.updateStatus(
            "tenant-a", "workspace-1", "agent-a", AgentStatus.ARCHIVED,
            NOW.plusSeconds(3), "lifecycle-admin");
        assertEquals(AgentStatus.ARCHIVED, archived.status());
        assertEquals(AgentStatus.ARCHIVED, store.find("tenant-a", "workspace-1", "agent-a")
            .orElseThrow().status());
        assertEquals(1, store.findVersion("tenant-a", "workspace-1", "agent-a", 1).orElseThrow()
            .version());
        assertEquals(1, published.version());

        AgentRecord same = store.updateStatus(
            "tenant-a", "workspace-1", "agent-a", AgentStatus.ARCHIVED,
            NOW.plusSeconds(4), "lifecycle-admin");
        assertEquals(AgentStatus.ARCHIVED, same.status());
        AgentRecord restored = store.updateStatus(
            "tenant-a", "workspace-1", "agent-a", AgentStatus.ACTIVE,
            NOW.plusSeconds(5), "lifecycle-admin");
        assertEquals(AgentStatus.ACTIVE, restored.status());
        assertEquals(PlatformException.Code.NOT_FOUND, assertThrows(PlatformException.class,
            () -> store.updateStatus("tenant-a", "workspace-1", "missing",
                AgentStatus.ARCHIVED, NOW, "admin")).code());
    }

    @Test
    void sqliteRestartKeepsDraftAndImmutableVersions(@TempDir Path directory) {
        String url = "jdbc:sqlite:" + directory.resolve("agents.db").toAbsolutePath()
            .toString().replace('\\', '/');
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        new JdbcSchemaMigrator(
            dataSource, jdbc, transactions(dataSource), Clock.systemUTC()).migrate();
        JdbcAgentDefinitionStore store = store(jdbc, dataSource);

        store.create(initial());
        AgentRecord updated = store.updateDraft(
            "tenant-a", "workspace-1", "agent-a", 1,
            new AgentDraftInput("Renamed", "desc", "Prompt v2", "default",
                List.of("orders_read")),
            NOW.plusSeconds(5), "editor");
        assertEquals(2, updated.draft().revision());
        AgentVersion v1 = store.publish(
            "tenant-a", "workspace-1", "agent-a", 2, NOW.plusSeconds(10), "publisher");
        assertEquals(1, v1.version());
        assertEquals(2, v1.sourceRevision());
        assertEquals("Prompt v2", v1.systemPrompt());
        assertEquals(List.of("orders_read"), v1.tools());
        assertEquals("publisher", v1.publishedBy());

        // A new connection and store instance simulate a process restart.
        DriverManagerDataSource reopenedDataSource = new DriverManagerDataSource(url);
        JdbcTemplate reopenedJdbc = new JdbcTemplate(reopenedDataSource);
        new JdbcSchemaMigrator(
            reopenedDataSource, reopenedJdbc, transactions(reopenedDataSource),
            Clock.systemUTC()).migrate();
        JdbcAgentDefinitionStore reopened = store(reopenedJdbc, reopenedDataSource);
        AgentRecord loaded = reopened.find("tenant-a", "workspace-1", "agent-a").orElseThrow();
        assertEquals("Renamed", loaded.draft().name());
        assertEquals("Prompt v2", loaded.draft().systemPrompt());
        assertEquals(2, loaded.draft().revision());
        assertEquals(1L, loaded.latestVersion());
        assertEquals(1L, loaded.publishedVersion());
        assertEquals(2L, loaded.publishedRevision());
        assertEquals("Prompt v2",
            reopened.findVersion("tenant-a", "workspace-1", "agent-a", 1)
                .orElseThrow().systemPrompt());

        // Same agentId in a different tenant is an independent definition.
        reopened.create(new AgentRecord(
            "tenant-b", "workspace-1", "agent-a",
            new AgentDraft("Other", "", "Other prompt", "default", List.of(),
                1L, NOW, "admin"),
            0L, null, 0L, NOW, "admin"));
        assertEquals("Prompt v2",
            reopened.find("tenant-a", "workspace-1", "agent-a")
                .orElseThrow().draft().systemPrompt());
        assertEquals("Other",
            reopened.find("tenant-b", "workspace-1", "agent-a")
                .orElseThrow().draft().name());
    }

    @Test
    void staleDraftWritesConflictAndDoNotOverwrite() {
        DriverManagerDataSource dataSource = h2("agent_store_conflict");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        migrate(dataSource, jdbc);
        JdbcAgentDefinitionStore store = store(jdbc, dataSource);
        store.create(initial());

        AgentRecord first = store.updateDraft(
            "tenant-a", "workspace-1", "agent-a", 1,
            new AgentDraftInput("First", "", "Prompt first", "default", List.of()),
            NOW, "editor-1");
        assertEquals(2, first.draft().revision());
        PlatformException conflict = assertThrows(PlatformException.class, () ->
            store.updateDraft(
                "tenant-a", "workspace-1", "agent-a", 1,
                new AgentDraftInput("Stale", "", "Prompt stale", "default", List.of()),
                NOW.plusSeconds(1), "editor-2"));
        assertEquals(PlatformException.Code.CONFLICT, conflict.code());
        assertEquals("First",
            store.find("tenant-a", "workspace-1", "agent-a")
                .orElseThrow().draft().name());
        PlatformException missing = assertThrows(PlatformException.class, () ->
            store.updateDraft(
                "tenant-a", "workspace-1", "missing", 1,
                new AgentDraftInput("x", "", "x", "default", List.of()), NOW, "admin"));
        assertEquals(PlatformException.Code.NOT_FOUND, missing.code());
        assertEquals(PlatformException.Code.CONFLICT, assertThrows(
            PlatformException.class, () -> store.create(initial())).code());
    }

    @Test
    void concurrentPublishAssignsOneVersionPerRevision() throws Exception {
        DriverManagerDataSource dataSource = h2("agent_store_publish");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        migrate(dataSource, jdbc);
        JdbcAgentDefinitionStore store = store(jdbc, dataSource);
        store.create(initial());

        List<Object> results = runConcurrently(2, index -> {
            try {
                return store.publish(
                    "tenant-a", "workspace-1", "agent-a", 1,
                    NOW.plusSeconds(index), "publisher-" + index);
            } catch (PlatformException conflict) {
                return conflict;
            }
        });
        long successes = results.stream().filter(AgentVersion.class::isInstance).count();
        long conflicts = results.stream()
            .filter(PlatformException.class::isInstance)
            .map(PlatformException.class::cast)
            .filter(error -> error.code() == PlatformException.Code.CONFLICT)
            .count();
        assertEquals(1, successes);
        assertEquals(1, conflicts);
        AgentRecord record = store.find("tenant-a", "workspace-1", "agent-a").orElseThrow();
        assertEquals(1L, record.latestVersion());
        assertEquals(1L, record.publishedVersion());
        List<AgentVersion> versions =
            store.versions("tenant-a", "workspace-1", "agent-a");
        assertEquals(1, versions.size());
        assertEquals(1L, versions.get(0).version());

        store.updateDraft("tenant-a", "workspace-1", "agent-a", 1,
            new AgentDraftInput("Second", "", "Prompt v2", "default", List.of()),
            NOW.plusSeconds(20), "editor");
        AgentVersion v2 = store.publish(
            "tenant-a", "workspace-1", "agent-a", 2, NOW.plusSeconds(30), "publisher");
        assertEquals(2, v2.version());
        assertEquals("Prompt v2", v2.systemPrompt());
        assertEquals("Prompt v1",
            store.findVersion("tenant-a", "workspace-1", "agent-a", 1)
                .orElseThrow().systemPrompt());
        assertEquals(2, store.versions("tenant-a", "workspace-1", "agent-a").size());
    }

    @Test
    void listUsesStableKeysetOrderWithinOneScope() {
        DriverManagerDataSource dataSource = h2("agent_store_list");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        migrate(dataSource, jdbc);
        JdbcAgentDefinitionStore store = store(jdbc, dataSource);
        for (int index = 0; index < 3; index++) {
            store.create(new AgentRecord(
                "tenant-a", "workspace-1", "agent-" + index,
                new AgentDraft("Name " + index, "", "Prompt", "default", List.of(),
                    1L, NOW.plusSeconds(index), "admin"),
                0L, null, 0L, NOW.plusSeconds(index), "admin"));
        }
        List<AgentRecord> page = store.list(
            "tenant-a", "workspace-1", null, null, 2);
        assertEquals(List.of("agent-2", "agent-1"),
            page.stream().map(AgentRecord::agentId).toList());
        List<AgentRecord> next = store.list(
            "tenant-a", "workspace-1",
            page.get(1).draft().updatedAt(), page.get(1).agentId(), 2);
        assertEquals(List.of("agent-0"),
            next.stream().map(AgentRecord::agentId).toList());
        assertTrue(store.list("tenant-b", "workspace-1", null, null, 10).isEmpty());
        assertTrue(store.latestVersion("tenant-a", "workspace-1", "agent-2").isEmpty());
    }

    @Test
    void knowledgeBindingsRoundTripAndPublishedVersionsStayImmutable() {
        DriverManagerDataSource dataSource = h2("agent_store_knowledge");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        migrate(dataSource, jdbc);
        JdbcAgentDefinitionStore store = store(jdbc, dataSource);
        store.create(initial());
        AgentRecord draft = store.updateDraft(
            "tenant-a", "workspace-1", "agent-a", 1,
            new AgentDraftInput(
                "Support", "desc", "Prompt v2", "default",
                List.of("orders_read"), List.of("kb_b", "kb_a", "kb_b"),
                7, 0.25, 9_000),
            NOW.plusSeconds(5), "editor");
        assertEquals(List.of("kb_a", "kb_b"), draft.draft().knowledgeBaseIds());
        assertEquals(7, draft.draft().knowledgeTopK());
        assertEquals(0.25, draft.draft().knowledgeMinScore(), 0.0001);
        assertEquals(9_000, draft.draft().knowledgeMaxContextChars());

        AgentVersion v1 = store.publish(
            "tenant-a", "workspace-1", "agent-a", 2, NOW.plusSeconds(10), "publisher");
        assertEquals(List.of("kb_a", "kb_b"), v1.knowledgeBaseIds());
        assertEquals(7, v1.knowledgeTopK());
        assertEquals(0.25, v1.knowledgeMinScore(), 0.0001);
        assertEquals(9_000, v1.knowledgeMaxContextChars());

        store.updateDraft(
            "tenant-a", "workspace-1", "agent-a", 2,
            new AgentDraftInput(
                "Support", "desc", "Prompt v3", "default",
                List.of("orders_read"), List.of("kb_c"), 3, 0.5, 4_096),
            NOW.plusSeconds(20), "editor");
        store.publish(
            "tenant-a", "workspace-1", "agent-a", 3, NOW.plusSeconds(30), "publisher");

        AgentVersion first = store.findVersion(
            "tenant-a", "workspace-1", "agent-a", 1).orElseThrow();
        assertEquals(List.of("kb_a", "kb_b"), first.knowledgeBaseIds());
        assertEquals(7, first.knowledgeTopK());
        AgentRecord loaded = store.find("tenant-a", "workspace-1", "agent-a").orElseThrow();
        assertEquals(List.of("kb_c"), loaded.draft().knowledgeBaseIds());
        assertEquals(3, loaded.draft().knowledgeTopK());
    }

    private static AgentRecord initial() {
        return new AgentRecord(
            "tenant-a", "workspace-1", "agent-a",
            new AgentDraft("Support", "desc", "Prompt v1", "default",
                List.of("orders_read"), 1L, NOW, "admin"),
            0L, null, 0L, NOW, "admin");
    }

    private static DriverManagerDataSource h2(String name) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
            "jdbc:h2:mem:" + name + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private static TransactionTemplate transactions(DriverManagerDataSource dataSource) {
        return new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    private static void migrate(DriverManagerDataSource dataSource, JdbcTemplate jdbc) {
        new JdbcSchemaMigrator(
            dataSource, jdbc, transactions(dataSource), Clock.systemUTC()).migrate();
    }

    private static JdbcAgentDefinitionStore store(
        JdbcTemplate jdbc, DriverManagerDataSource dataSource
    ) {
        return new JdbcAgentDefinitionStore(
            jdbc, transactions(dataSource), JsonMapper.builder().build());
    }

    private interface IndexedCallable {
        Object call(int index) throws Exception;
    }

    private static List<Object> runConcurrently(int threads, IndexedCallable action)
        throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int index = 0; index < threads; index++) {
                final int captured = index;
                Callable<Object> task = () -> {
                    ready.countDown();
                    start.await();
                    return action.call(captured);
                };
                futures.add(executor.submit(task));
            }
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }
}
