package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.knowledge.DocumentStatus;
import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeBaseStatus;
import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.KnowledgeText;
import com.agentx.platform.core.knowledge.search.KnowledgeChunkIndexEntry;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KnowledgeSearchIsolationTest {

    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private static final String TENANT = "tenant-a";
    private static final String WORKSPACE = "workspace-1";
    private static final String KB = "kb_authorized";
    private static final String EMBEDDING_MODEL = "contract-embedding";

    @Test
    void zeroLeakMatrixAcrossSqliteAndH2(@TempDir Path directory) {
        assertMatrix(h2DataSource(), "h2");
        assertMatrix(sqliteDataSource(directory.resolve("isolation.db")), "sqlite");
    }

    private void assertMatrix(DataSource dataSource, String engine) {
        Env env = env(dataSource);
        env.seed();
        KnowledgeSearchScope authorized = new KnowledgeSearchScope(
            TENANT, WORKSPACE, Set.of("employee"), Set.of(KB));
        assertEquals(1, env.index().findCandidates(
            authorized, EMBEDDING_MODEL, 8, 100).size(),
            engine + " authorized baseline");
        assertEquals(1, env.index().findCandidates(
            authorized, EMBEDDING_MODEL, 8, new float[]{1, 0, 0, 0, 0, 0, 0, 0},
            List.of("alpha"), 5_000, 5_000).size(),
            engine + " query-aware default falls back to the full candidate set");
        assertEquals("alpha keyword", env.jdbc().queryForObject(
            "SELECT search_tokens FROM agentx_knowledge_chunk_index "
                + "WHERE chunk_id = 'chk_child'", String.class),
            engine + " search tokens persisted from term counts");

        assertEquals(0, env.index().findCandidates(
            new KnowledgeSearchScope("tenant-b", WORKSPACE,
                Set.of("employee"), Set.of(KB)),
            EMBEDDING_MODEL, 8, 100).size(), engine + " cross-tenant");
        assertEquals(0, env.index().findCandidates(
            new KnowledgeSearchScope(TENANT, "workspace-2",
                Set.of("employee"), Set.of(KB)),
            EMBEDDING_MODEL, 8, 100).size(), engine + " cross-workspace");
        assertEquals(0, env.index().findCandidates(
            new KnowledgeSearchScope(TENANT, WORKSPACE,
                Set.of("auditor"), Set.of(KB)),
            EMBEDDING_MODEL, 8, 100).size(), engine + " role-mismatch");
        assertEquals(0, env.index().findCandidates(
            new KnowledgeSearchScope(TENANT, WORKSPACE, Set.of(), Set.of(KB)),
            EMBEDDING_MODEL, 8, 100).size(), engine + " empty-roles");
        assertEquals(0, env.index().findCandidates(
            new KnowledgeSearchScope(TENANT, WORKSPACE,
                Set.of("employee"), Set.of()),
            EMBEDDING_MODEL, 8, 100).size(), engine + " unbound-kb");

        env.store().updateChunkEnabled(
            TENANT, WORKSPACE, KB, "doc_1", "chk_child", false, NOW);
        assertEquals(0, env.candidates(authorized), engine + " disabled-child");
        env.store().updateChunkEnabled(
            TENANT, WORKSPACE, KB, "doc_1", "chk_child", true, NOW);
        env.store().updateChunkEnabled(
            TENANT, WORKSPACE, KB, "doc_1", "chk_parent", false, NOW);
        assertEquals(0, env.candidates(authorized), engine + " disabled-parent");
        env.store().updateChunkEnabled(
            TENANT, WORKSPACE, KB, "doc_1", "chk_parent", true, NOW);

        env.jdbc().update(
            "UPDATE agentx_knowledge_base SET status = 'ARCHIVED' WHERE kb_id = ?",
            KB);
        assertEquals(0, env.candidates(authorized), engine + " archived-kb");
        env.jdbc().update(
            "UPDATE agentx_knowledge_base SET status = 'ACTIVE' WHERE kb_id = ?",
            KB);

        env.jdbc().update(
            "UPDATE agentx_knowledge_document SET status = 'PARSING' "
                + "WHERE document_id = 'doc_1'");
        assertEquals(0, env.candidates(authorized), engine + " non-ready-document");
        env.jdbc().update(
            "UPDATE agentx_knowledge_document SET status = 'READY' "
                + "WHERE document_id = 'doc_1'");

        env.jdbc().update(
            "UPDATE agentx_knowledge_chunk SET content = 'stale content', "
                + "content_sha256 = 'stale-sha' WHERE chunk_id = 'chk_child'");
        assertEquals(0, env.candidates(authorized), engine + " stale-index-sha");
    }

    private Env env(DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(
            dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JdbcKnowledgeStore store = new JdbcKnowledgeStore(
            jdbc, transactions, JsonMapper.builder().build());
        JdbcKnowledgeSearchIndex index = new JdbcKnowledgeSearchIndex(
            jdbc, transactions, JsonMapper.builder().build());
        return new Env(jdbc, store, index);
    }

    private static DataSource h2DataSource() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:isolation_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private static DataSource sqliteDataSource(Path file) {
        return new DriverManagerDataSource(
            "jdbc:sqlite:" + file.toAbsolutePath().toString().replace('\\', '/'));
    }

    private record Env(
        JdbcTemplate jdbc,
        JdbcKnowledgeStore store,
        JdbcKnowledgeSearchIndex index
    ) {
        private void seed() {
            store.insertBase(new KnowledgeBase(
                TENANT, WORKSPACE, KB, "Orders", "Orders handbook",
                KnowledgeBaseStatus.ACTIVE, KnowledgeChunkConfig.defaults(),
                List.of("employee"), EMBEDDING_MODEL,
                1, NOW, "admin", NOW, "admin"));
            byte[] raw = "alpha keyword".getBytes(StandardCharsets.UTF_8);
            store.insertDocument(new KnowledgeDocument(
                "doc_1", TENANT, WORKSPACE, KB, "orders.md", "text/markdown",
                raw.length, KnowledgeText.sha256Hex(raw), raw,
                DocumentStatus.READY, null, null, null, 1, NOW, NOW, NOW));
            String childContent = "alpha keyword";
            KnowledgeChunk parent = new KnowledgeChunk(
                "chk_parent", TENANT, WORKSPACE, KB, "doc_1", null, 0,
                "Orders", "line:1-2", "Parent context for alpha", 4, true,
                KnowledgeText.sha256Hex("Parent context for alpha"), NOW, NOW);
            KnowledgeChunk child = new KnowledgeChunk(
                "chk_child", TENANT, WORKSPACE, KB, "doc_1", "chk_parent", 1,
                "Orders", "line:1-2", childContent, 2, true,
                KnowledgeText.sha256Hex(childContent), NOW, NOW);
            store.replaceChunks("doc_1", List.of(parent, child));
            index.replaceDocumentIndex("doc_1", List.of(new KnowledgeChunkIndexEntry(
                "chk_child", TENANT, WORKSPACE, KB, "doc_1", true,
                EMBEDDING_MODEL, 8, new float[]{1, 0, 0, 0, 0, 0, 0, 0},
                2, Map.of("alpha", 1, "keyword", 1),
                child.contentSha256(), NOW)));
        }

        private int candidates(KnowledgeSearchScope scope) {
            return index.findCandidates(scope, EMBEDDING_MODEL, 8, 100).size();
        }
    }
}
