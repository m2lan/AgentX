package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.knowledge.DocumentStatus;
import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeBaseStatus;
import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.KnowledgeText;
import com.agentx.platform.core.knowledge.search.KnowledgeChunkIndexEntry;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchCandidate;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real PostgreSQL + pgvector acceptance suite. Skipped unless
 * AGENTX_PG_TEST_URL points at a PostgreSQL database where the pgvector
 * extension is available (for example pgvector/pgvector:pg16).
 */
@EnabledIfEnvironmentVariable(named = "AGENTX_PG_TEST_URL", matches = ".+")
class PgVectorKnowledgeSearchIndexTest {

    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");
    private static final String TENANT = "tenant-a";
    private static final String WORKSPACE = "workspace-1";
    private static final String KB = "kb_authorized";
    private static final String DOC = "doc_1";
    private static final String CHILD = "chk_child";
    private static final String PARENT = "chk_parent";
    private static final String EMBEDDING_MODEL = "contract-embedding";
    private static final int DIMENSIONS = 8;
    private static final float[] QUERY_VECTOR =
        {1, 0, 0, 0, 0, 0, 0, 0};

    private PGSimpleDataSource dataSource;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private ObjectMapper json;
    private PgVectorIndexConfig config;
    private PgVectorSchemaInitializer initializer;
    private PgVectorKnowledgeSearchIndex index;
    private JdbcKnowledgeStore store;
    private JdbcKnowledgeSearchIndex baseIndex;

    @BeforeEach
    void setUp() {
        dataSource = dataSource(System.getenv("AGENTX_PG_TEST_URL"));
        jdbc = new JdbcTemplate(dataSource);
        transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        Assumptions.assumeTrue(
            vectorExtensionAvailable(jdbc),
            "PostgreSQL pgvector extension is not available; skipping pgvector tests");
        jdbc.execute("DROP SCHEMA IF EXISTS public CASCADE");
        jdbc.execute("CREATE SCHEMA public");
        json = JsonMapper.builder().build();
        new JdbcSchemaMigrator(
            dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        config = new PgVectorIndexConfig(DIMENSIONS, 16, 64, 100, true, 20_000, true);
        initializer = new PgVectorSchemaInitializer(
            dataSource, jdbc, transactions, json, config);
        boolean iterative = initializer.initialize(DIMENSIONS);
        index = new PgVectorKnowledgeSearchIndex(
            jdbc, transactions, json, config, iterative);
        baseIndex = new JdbcKnowledgeSearchIndex(jdbc, transactions, json);
        store = new JdbcKnowledgeStore(jdbc, transactions, json);
    }

    @Test
    void zeroLeakMatrixAcrossVectorAndLexicalRoutes() {
        seedAuthorized();
        KnowledgeSearchScope authorized = new KnowledgeSearchScope(
            TENANT, WORKSPACE, Set.of("employee"), Set.of(KB));
        assertEquals(1, candidates(authorized).size(), "authorized baseline");
        assertEquals(1, query(authorized, 100, 0).size(), "vector route baseline");
        assertEquals(1, query(authorized, 0, 100).size(), "lexical route baseline");

        assertEquals(0, candidates(new KnowledgeSearchScope(
            "tenant-b", WORKSPACE, Set.of("employee"), Set.of(KB))).size(),
            "cross-tenant");
        assertEquals(0, candidates(new KnowledgeSearchScope(
            TENANT, "workspace-2", Set.of("employee"), Set.of(KB))).size(),
            "cross-workspace");
        assertEquals(0, candidates(new KnowledgeSearchScope(
            TENANT, WORKSPACE, Set.of("auditor"), Set.of(KB))).size(),
            "role-mismatch");
        assertEquals(0, candidates(new KnowledgeSearchScope(
            TENANT, WORKSPACE, Set.of(), Set.of(KB))).size(),
            "empty-roles");
        assertEquals(0, candidates(new KnowledgeSearchScope(
            TENANT, WORKSPACE, Set.of("employee"), Set.of())).size(),
            "unbound-kb");
        assertEquals(0, candidates(new KnowledgeSearchScope(
            TENANT, WORKSPACE, Set.of("employee"),
            Set.of("kb_other"))).size(), "other-kb");

        store.updateChunkEnabled(
            TENANT, WORKSPACE, KB, DOC, CHILD, false, NOW);
        assertEquals(0, candidates(authorized).size(), "disabled-child");
        store.updateChunkEnabled(
            TENANT, WORKSPACE, KB, DOC, CHILD, true, NOW);
        assertEquals(1, candidates(authorized).size(), "child-re-enabled");

        store.updateChunkEnabled(
            TENANT, WORKSPACE, KB, DOC, PARENT, false, NOW);
        assertEquals(0, candidates(authorized).size(), "disabled-parent");
        store.updateChunkEnabled(
            TENANT, WORKSPACE, KB, DOC, PARENT, true, NOW);
        assertEquals(1, candidates(authorized).size(), "parent-re-enabled");

        index.updateChunkEnabled(
            TENANT, WORKSPACE, KB, DOC, CHILD, false, NOW);
        assertEquals(0, candidates(authorized).size(), "disabled-index-row");
        index.updateChunkEnabled(
            TENANT, WORKSPACE, KB, DOC, CHILD, true, NOW);
        assertEquals(1, candidates(authorized).size(), "index-row-re-enabled");

        jdbc.update("UPDATE agentx_knowledge_base SET status = 'ARCHIVED' WHERE kb_id = ?", KB);
        assertEquals(0, candidates(authorized).size(), "archived-kb");
        jdbc.update("UPDATE agentx_knowledge_base SET status = 'ACTIVE' WHERE kb_id = ?", KB);

        jdbc.update(
            "UPDATE agentx_knowledge_document SET status = 'PARSING' WHERE document_id = ?",
            DOC);
        assertEquals(0, candidates(authorized).size(), "non-ready-document");
        jdbc.update(
            "UPDATE agentx_knowledge_document SET status = 'READY' WHERE document_id = ?",
            DOC);

        jdbc.update(
            "UPDATE agentx_knowledge_chunk SET content = 'stale content', "
                + "content_sha256 = 'stale-sha' WHERE chunk_id = ?", CHILD);
        assertEquals(0, candidates(authorized).size(), "stale-index-sha");
    }

    @Test
    void lexicalRouteMatchesChineseAndEnglishTokenizedTerms() {
        seedBase(KB, List.of("employee"));
        seedDocument(DOC, KB, "mixed.md", "mixed");
        List<KnowledgeChunk> chunks = List.of(
            chunk(PARENT, null, 0, "parent context", PARENT),
            chunk("chk_en", PARENT, 1, "The invoice payment keyword", "en"),
            chunk("chk_zh", PARENT, 2, "知识库检索引擎", "zh"));
        store.replaceChunks(DOC, chunks);
        // KnowledgeTokenizer emits Latin words as lowercase terms and CJK runs
        // as character bigrams: 知识 识库 库检 检索 索引 引擎.
        index.replaceDocumentIndex(DOC, List.of(
            entry(chunks.get(1), new float[]{1, 0, 0, 0, 0, 0, 0, 0},
                Map.of("invoice", 1, "payment", 1, "keyword", 1)),
            entry(chunks.get(2), new float[]{0, 1, 0, 0, 0, 0, 0, 0},
                Map.of("知识", 1, "识库", 1, "库检", 1, "检索", 1,
                    "索引", 1, "引擎", 1))));
        KnowledgeSearchScope scope = new KnowledgeSearchScope(
            TENANT, WORKSPACE, Set.of("employee"), Set.of(KB));

        List<KnowledgeSearchCandidate> english = index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, null,
            List.of("keyword", "invoice"), 0, 100);
        assertEquals(List.of("chk_en"),
            english.stream().map(KnowledgeSearchCandidate::chunkId).toList());

        List<KnowledgeSearchCandidate> chinese = index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, null,
            List.of("知识", "识库", "库检", "检索", "索引", "引擎"), 0, 100);
        assertEquals(List.of("chk_zh"),
            chinese.stream().map(KnowledgeSearchCandidate::chunkId).toList());

        List<KnowledgeSearchCandidate> chineseBigram = index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, null,
            List.of("检索"), 0, 100);
        assertEquals(List.of("chk_zh"),
            chineseBigram.stream().map(KnowledgeSearchCandidate::chunkId).toList());

        List<KnowledgeSearchCandidate> miss = index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, null,
            List.of("nonexistentterm"), 0, 100);
        assertTrue(miss.isEmpty());
    }

    @Test
    void tailTargetBeyondFiveThousandCandidatesIsRecallable() {
        seedBase(KB, List.of("employee"));
        seedDocument(DOC, KB, "bulk.md", "bulk");
        int fillers = 5_100;
        List<KnowledgeChunk> chunks = new ArrayList<>(fillers + 2);
        chunks.add(chunk(PARENT, null, 0, "bulk parent context", "parent"));
        List<KnowledgeChunkIndexEntry> entries = new ArrayList<>(fillers + 1);
        for (int i = 0; i < fillers; i++) {
            String id = String.format("chk_a%05d", i);
            String content = "filler alpha token " + i;
            KnowledgeChunk filler = child(id, i + 1, content);
            chunks.add(filler);
            entries.add(entry(filler, new float[]{0, 1, 0, 0, 0, 0, 0, 0},
                Map.of("filler", 1, "alpha", 1, "token", 1)));
        }
        KnowledgeChunk target = child(
            "chk_z_target", fillers + 1, "tailneedle unique target marker");
        chunks.add(target);
        entries.add(entry(target, QUERY_VECTOR,
            Map.of("tailneedle", 1, "unique", 1, "target", 1, "marker", 1)));
        store.replaceChunks(DOC, chunks);
        index.replaceDocumentIndex(DOC, entries);

        KnowledgeSearchScope scope = new KnowledgeSearchScope(
            TENANT, WORKSPACE, Set.of("employee"), Set.of(KB));
        List<KnowledgeSearchCandidate> legacy = index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, 5_000);
        assertEquals(5_000, legacy.size());
        assertFalse(legacy.stream().anyMatch(c -> c.chunkId().equals("chk_z_target")),
            "jdbc-style chunk_id LIMIT 5000 truncates the tail target");

        List<KnowledgeSearchCandidate> vector = index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, QUERY_VECTOR,
            List.of("tailneedle"), 5_000, 0);
        assertTrue(vector.stream().anyMatch(c -> c.chunkId().equals("chk_z_target")),
            "vector Top-K reaches the tail target");

        List<KnowledgeSearchCandidate> lexical = index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, null,
            List.of("tailneedle"), 0, 5_000);
        assertEquals(List.of("chk_z_target"),
            lexical.stream().map(KnowledgeSearchCandidate::chunkId).toList());

        List<KnowledgeSearchCandidate> union = index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, QUERY_VECTOR,
            List.of("tailneedle"), 5_000, 5_000);
        assertTrue(union.stream().anyMatch(c -> c.chunkId().equals("chk_z_target")),
            "authorized union recalls the tail target");
        assertEquals(1, union.stream()
            .filter(c -> c.chunkId().equals("chk_z_target")).count(),
            "union is deduplicated by chunk_id");
    }

    @Test
    void reindexAndDeletesKeepPgVectorRowsInSync() {
        seedAuthorized();
        KnowledgeSearchScope scope = new KnowledgeSearchScope(
            TENANT, WORKSPACE, Set.of("employee"), Set.of(KB));
        assertEquals(List.of(CHILD), index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, null,
            List.of("alpha"), 0, 100).stream()
            .map(KnowledgeSearchCandidate::chunkId).toList());

        KnowledgeChunk updated = new KnowledgeChunk(
            CHILD, TENANT, WORKSPACE, KB, DOC, PARENT, 1,
            "Orders", "line:1-2", "newtoken beta", 2, true,
            KnowledgeText.sha256Hex("newtoken beta"), NOW, NOW);
        store.replaceChunks(DOC, List.of(
            chunk(PARENT, null, 0, "Parent context for alpha", "parent"), updated));
        index.upsertChunkIndex(entry(updated, new float[]{0, 1, 0, 0, 0, 0, 0, 0},
            Map.of("newtoken", 1, "beta", 1)));

        assertTrue(index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, null,
            List.of("alpha"), 0, 100).isEmpty(), "old terms removed after reindex");
        assertEquals(List.of(CHILD), index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, null,
            List.of("newtoken"), 0, 100).stream()
            .map(KnowledgeSearchCandidate::chunkId).toList());
        Double distance = jdbc.queryForObject(
            "SELECT (embedding <=> ?::vector) FROM agentx_knowledge_chunk_pgvector "
                + "WHERE chunk_id = ?", Double.class,
            "[0,1,0,0,0,0,0,0]", CHILD);
        assertNotNull(distance);
        assertTrue(distance < 0.0001, "pgvector embedding updated by reindex");
        assertEquals(1, pgVectorRows());

        index.deleteChunkIndex("tenant-b", WORKSPACE, KB, DOC, CHILD);
        assertEquals(1, pgVectorRows(),
            "scoped delete must not remove another tenant's vector row");
        index.deleteChunkIndex(TENANT, WORKSPACE, KB, DOC, CHILD);
        assertEquals(0, pgVectorRows());
        assertTrue(index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, null,
            List.of("newtoken"), 0, 100).isEmpty());

        index.replaceDocumentIndex(DOC, List.of(
            entry(updated, new float[]{0, 1, 0, 0, 0, 0, 0, 0},
                Map.of("newtoken", 1, "beta", 1))));
        assertEquals(1, pgVectorRows());
        index.deleteDocumentIndex(DOC);
        assertEquals(0, pgVectorRows());
        assertTrue(index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS, null,
            List.of("alpha"), 0, 100).isEmpty());
    }

    @Test
    void schemaInitializerCreatesVectorTableAndIndexes() {
        String embeddingType = jdbc.queryForObject(
            "SELECT format_type(atttypid, atttypmod) FROM pg_attribute "
                + "WHERE attrelid = '" + PgVectorSchemaInitializer.VECTOR_TABLE
                + "'::regclass AND attname = 'embedding'", String.class);
        assertEquals("vector(" + DIMENSIONS + ")", embeddingType);
        String hnsw = jdbc.queryForObject(
            "SELECT indexdef FROM pg_indexes WHERE indexname = ?", String.class,
            PgVectorSchemaInitializer.HNSW_INDEX);
        assertTrue(hnsw.contains("USING hnsw"), hnsw);
        assertTrue(hnsw.contains("vector_cosine_ops"), hnsw);
        assertTrue(hnsw.contains("m='16'") || hnsw.contains("m=16"), hnsw);
        String lexical = jdbc.queryForObject(
            "SELECT indexdef FROM pg_indexes WHERE indexname = ?", String.class,
            PgVectorSchemaInitializer.LEXICAL_INDEX);
        assertTrue(lexical.contains("USING gin"), lexical);
        assertTrue(lexical.contains("to_tsvector('simple'"), lexical);
        assertTrue(lexical.contains("search_tokens"), lexical);
        Integer extensions = jdbc.queryForObject(
            "SELECT COUNT(*) FROM pg_extension WHERE extname = 'vector'", Integer.class);
        assertEquals(1, extensions);
    }

    @Test
    void initializerBackfillsLegacyIndexRows() {
        seedBase(KB, List.of("employee"));
        seedDocument(DOC, KB, "legacy.md", "legacy");
        KnowledgeChunk child = child(CHILD, 1, "alpha keyword");
        store.replaceChunks(DOC, List.of(
            chunk(PARENT, null, 0, "Parent context for alpha", "parent"), child));
        baseIndex.replaceDocumentIndex(DOC, List.of(
            entry(child, QUERY_VECTOR, Map.of("alpha", 1, "keyword", 1))));
        jdbc.update("UPDATE agentx_knowledge_chunk_index SET search_tokens = NULL");
        jdbc.update("DELETE FROM agentx_knowledge_chunk_pgvector");

        initializer.initialize(DIMENSIONS);

        assertEquals("alpha keyword", jdbc.queryForObject(
            "SELECT search_tokens FROM agentx_knowledge_chunk_index WHERE chunk_id = ?",
            String.class, CHILD));
        assertEquals(1, pgVectorRows());
        KnowledgeSearchScope scope = new KnowledgeSearchScope(
            TENANT, WORKSPACE, Set.of("employee"), Set.of(KB));
        assertEquals(1, candidates(scope).size(),
            "backfilled row is searchable through both routes");
    }

    @Test
    void failsFastOnEmbeddingDimensionMismatch() {
        IllegalStateException error = assertThrows(
            IllegalStateException.class, () -> initializer.initialize(DIMENSIONS + 8));
        assertTrue(error.getMessage().contains("dimensions"), error.getMessage());
        PgVectorIndexConfig other = new PgVectorIndexConfig(
            DIMENSIONS + 8, 16, 64, 100, true, 20_000, true);
        PgVectorSchemaInitializer mismatched = new PgVectorSchemaInitializer(
            dataSource, jdbc, transactions, json, other);
        IllegalStateException configError = assertThrows(
            IllegalStateException.class, () -> mismatched.initialize(DIMENSIONS));
        assertTrue(configError.getMessage().contains("dimensions"), configError.getMessage());
    }

    @Test
    void failsFastWhenVectorExtensionIsUnavailable() {
        String plainUrl = System.getenv("AGENTX_PG_NO_VECTOR_TEST_URL");
        Assumptions.assumeTrue(
            plainUrl != null && !plainUrl.isBlank(),
            "set AGENTX_PG_NO_VECTOR_TEST_URL to a PostgreSQL database without pgvector");
        PGSimpleDataSource plain = dataSource(plainUrl);
        JdbcTemplate plainJdbc = new JdbcTemplate(plain);
        TransactionTemplate plainTransactions =
            new TransactionTemplate(new DataSourceTransactionManager(plain));
        plainJdbc.execute("DROP SCHEMA IF EXISTS public CASCADE");
        plainJdbc.execute("CREATE SCHEMA public");
        new JdbcSchemaMigrator(
            plain, plainJdbc, plainTransactions, Clock.systemUTC()).migrate();
        PgVectorSchemaInitializer plainInitializer = new PgVectorSchemaInitializer(
            plain, plainJdbc, plainTransactions, json, config);

        IllegalStateException error = assertThrows(
            IllegalStateException.class, () -> plainInitializer.initialize(DIMENSIONS));

        assertTrue(error.getMessage().toLowerCase().contains("vector"), error.getMessage());
        assertTrue(error.getMessage().contains("refusing to fall back to jdbc"),
            error.getMessage());
    }

    private List<KnowledgeSearchCandidate> candidates(KnowledgeSearchScope scope) {
        return query(scope, 100, 100);
    }

    private List<KnowledgeSearchCandidate> query(
        KnowledgeSearchScope scope,
        int vectorTopK,
        int lexicalTopK
    ) {
        return index.findCandidates(
            scope, EMBEDDING_MODEL, DIMENSIONS,
            vectorTopK > 0 ? QUERY_VECTOR : null,
            List.of("alpha", "keyword"), vectorTopK, lexicalTopK);
    }

    private void seedAuthorized() {
        seedBase(KB, List.of("employee"));
        seedDocument(DOC, KB, "orders.md", "orders");
        KnowledgeChunk child = child(CHILD, 1, "alpha keyword");
        store.replaceChunks(DOC, List.of(
            chunk(PARENT, null, 0, "Parent context for alpha", "parent"), child));
        index.replaceDocumentIndex(DOC, List.of(
            entry(child, QUERY_VECTOR, Map.of("alpha", 1, "keyword", 1))));
    }

    private void seedBase(String kbId, List<String> roles) {
        store.insertBase(new KnowledgeBase(
            TENANT, WORKSPACE, kbId, "Orders", "Orders handbook",
            KnowledgeBaseStatus.ACTIVE, KnowledgeChunkConfig.defaults(),
            roles, EMBEDDING_MODEL, 1, NOW, "admin", NOW, "admin"));
    }

    private void seedDocument(String documentId, String kbId, String filename, String seed) {
        byte[] raw = seed.getBytes(StandardCharsets.UTF_8);
        store.insertDocument(new KnowledgeDocument(
            documentId, TENANT, WORKSPACE, kbId, filename, "text/markdown",
            raw.length, KnowledgeText.sha256Hex(raw), raw,
            DocumentStatus.READY, null, null, null, 1, NOW, NOW, NOW));
    }

    private KnowledgeChunk chunk(
        String chunkId,
        String parentId,
        int position,
        String content,
        String salt
    ) {
        return new KnowledgeChunk(
            chunkId, TENANT, WORKSPACE, KB, DOC, parentId, position,
            "Orders", "line:" + position, content, 2, true,
            KnowledgeText.sha256Hex(content), NOW, NOW);
    }

    private KnowledgeChunk child(String chunkId, int position, String content) {
        return new KnowledgeChunk(
            chunkId, TENANT, WORKSPACE, KB, DOC, PARENT, position,
            "Orders", "line:" + position, content, 2, true,
            KnowledgeText.sha256Hex(content), NOW, NOW);
    }

    private KnowledgeChunkIndexEntry entry(
        KnowledgeChunk chunk,
        float[] embedding,
        Map<String, Integer> terms
    ) {
        return new KnowledgeChunkIndexEntry(
            chunk.chunkId(), TENANT, WORKSPACE, KB, DOC, true,
            EMBEDDING_MODEL, DIMENSIONS, embedding,
            terms.values().stream().mapToInt(Integer::intValue).sum(),
            terms, chunk.contentSha256(), NOW);
    }

    private int pgVectorRows() {
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_knowledge_chunk_pgvector", Integer.class);
        return count == null ? 0 : count;
    }

    private static PGSimpleDataSource dataSource(String url) {
        PGSimpleDataSource source = new PGSimpleDataSource();
        source.setUrl(url);
        source.setUser(System.getenv("AGENTX_PG_TEST_USER"));
        source.setPassword(System.getenv("AGENTX_PG_TEST_PASSWORD"));
        return source;
    }

    private static boolean vectorExtensionAvailable(JdbcTemplate jdbc) {
        try {
            Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pg_available_extensions WHERE name = 'vector'",
                Integer.class);
            return count != null && count > 0;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
