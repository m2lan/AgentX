package com.agentx.platform.server.worker;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.knowledge.DocumentStatus;
import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.KnowledgeService;
import com.agentx.platform.core.knowledge.KnowledgeStore;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import com.agentx.platform.core.model.ContractEmbeddingClient;
import com.agentx.platform.knowledge.chunk.ParentChildChunker;
import com.agentx.platform.knowledge.parse.DefaultDocumentParser;
import com.agentx.platform.knowledge.parse.DocumentParseInput;
import com.agentx.platform.knowledge.parse.DocumentParser;
import com.agentx.platform.knowledge.parse.KnowledgeParseLimits;
import com.agentx.platform.knowledge.parse.ParsedDocument;
import com.agentx.platform.knowledge.search.KnowledgeIndexer;
import com.agentx.platform.knowledge.search.KnowledgeTokenizer;
import com.agentx.platform.persistence.jdbc.JdbcKnowledgeStore;
import com.agentx.platform.persistence.jdbc.JdbcKnowledgeSearchIndex;
import com.agentx.platform.persistence.jdbc.JdbcSchemaMigrator;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnowledgeIngestionWorkerTest {

    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String TENANT = "tenant-a";
    private static final String WORKSPACE = "workspace-1";

    @Test
    void ingestsMarkdownIntoParentChildChunksAndMarksReady() {
        Harness h = harness();
        KnowledgeBase base = h.createBase();
        KnowledgeDocument document = h.upload(base,
            "manual.md",
            "# 订单\n\n订单状态查询说明。\n\n## 接口\n\nGET /orders\n");
        KnowledgeIngestionWorker worker = h.worker(
            new DefaultDocumentParser(), "worker-success", 10, 60_000);

        assertEquals(1, worker.processAvailable());

        KnowledgeDocument ready = h.document(base, document);
        assertEquals(DocumentStatus.READY, ready.status());
        assertEquals(1, ready.attemptCount());
        assertEquals(null, ready.leaseOwner());
        assertTrue(ready.indexedAt() != null);
        List<KnowledgeChunk> chunks = h.store.listChunks(
            TENANT, WORKSPACE, base.kbId(), document.documentId(), null, null, 100);
        assertTrue(chunks.size() >= 4);
        assertTrue(chunks.stream().anyMatch(chunk -> chunk.parentChunkId() == null));
        assertTrue(chunks.stream().anyMatch(chunk -> chunk.parentChunkId() != null));
        assertTrue(chunks.stream().anyMatch(chunk ->
            chunk.headingPath().equals("订单 > 接口")
                && chunk.locator().startsWith("line:")));
        assertEquals(chunks.stream().filter(chunk -> chunk.parentChunkId() != null).count(),
            h.searchIndex.findCandidates(
                new KnowledgeSearchScope(
                    TENANT, WORKSPACE, Set.of(), Set.of(base.kbId())),
                ContractEmbeddingClient.MODEL,
                ContractEmbeddingClient.DEFAULT_DIMENSIONS,
                100).size());
    }

    @Test
    void parseFailureStoresOnlyFixedCodeAndNeverPersistsSourceText() {
        Harness h = harness();
        KnowledgeBase base = h.createBase();
        String secret = "SYNTHETIC_DOCUMENT_BODY_MUST_NOT_LEAK";
        KnowledgeDocument document = h.upload(base, "broken.pdf", secret);
        KnowledgeIngestionWorker worker = h.worker(
            new DefaultDocumentParser(), "worker-failure", 10, 60_000);

        assertEquals(0, worker.processAvailable());

        KnowledgeDocument failed = h.document(base, document);
        assertEquals(DocumentStatus.FAILED, failed.status());
        assertEquals("MALFORMED", failed.errorCode());
        assertFalse(failed.errorCode().contains(secret));
        assertEquals(0, h.chunks(base, document).size());
        assertEquals(0, h.searchIndex.findCandidates(
            new KnowledgeSearchScope(
                TENANT, WORKSPACE, Set.of(), Set.of(base.kbId())),
            ContractEmbeddingClient.MODEL,
            ContractEmbeddingClient.DEFAULT_DIMENSIONS,
            100).size());
        assertEquals(0, (int) h.jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_knowledge_document WHERE error_code LIKE ?",
            Integer.class, "%" + secret + "%"));
    }

    @Test
    void twoWorkersConcurrentlyOwnEachDocumentExactlyOnce() throws Exception {
        Harness h = harness();
        KnowledgeBase base = h.createBase();
        for (int i = 0; i < 6; i++) {
            h.upload(base, "doc-" + i + ".md", "# Document " + i + "\n\nBody " + i);
        }
        AtomicInteger parserCalls = new AtomicInteger();
        DocumentParser counting = (input, limits) -> {
            parserCalls.incrementAndGet();
            return new DefaultDocumentParser().parse(input, limits);
        };
        KnowledgeIngestionWorker first = h.worker(counting, "worker-a", 10, 60_000);
        KnowledgeIngestionWorker second = h.worker(counting, "worker-b", 10, 60_000);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> firstRun = pool.submit(() -> {
                start.await();
                return first.processAvailable();
            });
            Future<Integer> secondRun = pool.submit(() -> {
                start.await();
                return second.processAvailable();
            });
            start.countDown();
            int completed = firstRun.get(20, TimeUnit.SECONDS)
                + secondRun.get(20, TimeUnit.SECONDS);
            assertEquals(6, completed);
            assertEquals(6, parserCalls.get());
        } finally {
            pool.shutdownNow();
        }
        var page = h.service.listDocuments(TENANT, WORKSPACE, base.kbId(), null, 100);
        assertTrue(page.items().stream().allMatch(document ->
            document.status() == DocumentStatus.READY));
    }

    @Test
    void expiredLeaseIsReclaimedAndDocumentRecovers() {
        Harness h = harness();
        KnowledgeBase base = h.createBase();
        KnowledgeDocument document = h.upload(
            base, "recover.md", "# Recover\n\nRecovered body");
        h.jdbc.update(
            """
                UPDATE agentx_knowledge_document
                SET status = 'PARSING', lease_owner = 'dead-worker',
                    lease_expires_at = ?, attempt_count = 1
                WHERE document_id = ?
                """,
            NOW.minusSeconds(1).toEpochMilli(), document.documentId());

        KnowledgeIngestionWorker worker = h.worker(
            new DefaultDocumentParser(), "worker-recover", 10, 60_000);
        assertEquals(1, worker.processAvailable());

        KnowledgeDocument recovered = h.document(base, document);
        assertEquals(DocumentStatus.READY, recovered.status());
        assertEquals(2, recovered.attemptCount());
        assertTrue(h.chunks(base, document).size() >= 2);
    }

    @Test
    void lostLeaseDuringEmbeddingAbortsWithoutWritingIndexOrFailingDocument() {
        Harness h = harness();
        KnowledgeBase base = h.createBase();
        KnowledgeDocument document = h.upload(
            base, "slow.md", "# Slow\n\nRemote embedding body");
        com.agentx.platform.core.model.EmbeddingClient stealing =
            new com.agentx.platform.core.model.EmbeddingClient() {
                private final ContractEmbeddingClient delegate = new ContractEmbeddingClient();

                @Override
                public String model() {
                    return delegate.model();
                }

                @Override
                public int dimensions() {
                    return delegate.dimensions();
                }

                @Override
                public List<float[]> embed(List<String> texts) {
                    h.jdbc.update(
                        "UPDATE agentx_knowledge_document SET lease_owner = 'other-worker' "
                            + "WHERE document_id = ?",
                        document.documentId());
                    return delegate.embed(texts);
                }
            };
        KnowledgeIngestionWorker worker = new KnowledgeIngestionWorker(
            h.store, new DefaultDocumentParser(), new ParentChildChunker(),
            new KnowledgeIndexer(h.searchIndex, stealing, new KnowledgeTokenizer()),
            KnowledgeParseLimits.defaults(), CLOCK,
            20, 60_000, 10, "worker-slow");

        assertEquals(0, worker.processAvailable());

        KnowledgeDocument current = h.document(base, document);
        assertEquals(DocumentStatus.INDEXING, current.status());
        assertEquals("other-worker", current.leaseOwner());
        assertEquals(0, h.jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_knowledge_chunk_index WHERE document_id = ?",
            Integer.class, document.documentId()));
    }

    private Harness harness() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:knowledge_worker_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(
            dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JdbcKnowledgeStore store = new JdbcKnowledgeStore(
            jdbc, transactions, JsonMapper.builder().build());
        JdbcKnowledgeSearchIndex searchIndex = new JdbcKnowledgeSearchIndex(
            jdbc, transactions, JsonMapper.builder().build());
        KnowledgeService service = new KnowledgeService(
            store, new RoleCatalog(List.of()), CLOCK);
        return new Harness(jdbc, store, searchIndex, service);
    }

    private static final class Harness {

        private final JdbcTemplate jdbc;
        private final KnowledgeStore store;
        private final JdbcKnowledgeSearchIndex searchIndex;
        private final KnowledgeService service;

        private Harness(
            JdbcTemplate jdbc,
            KnowledgeStore store,
            JdbcKnowledgeSearchIndex searchIndex,
            KnowledgeService service
        ) {
            this.jdbc = jdbc;
            this.store = store;
            this.searchIndex = searchIndex;
            this.service = service;
        }

        KnowledgeBase createBase() {
            return service.createBase(
                TENANT, WORKSPACE, "Orders", "Orders handbook",
                KnowledgeChunkConfig.defaults(), List.of(),
                "contract-embedding", "admin");
        }

        KnowledgeDocument upload(KnowledgeBase base, String filename, String content) {
            String mime = filename.endsWith(".pdf") ? "application/pdf"
                : filename.endsWith(".txt") ? "text/plain"
                : filename.endsWith(".json") ? "application/json"
                : filename.endsWith(".csv") ? "text/csv"
                : "text/markdown";
            return service.uploadDocument(
                TENANT, WORKSPACE, base.kbId(), filename, mime,
                content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        KnowledgeDocument document(KnowledgeBase base, KnowledgeDocument document) {
            return store.findDocument(
                TENANT, WORKSPACE, base.kbId(), document.documentId()).orElseThrow();
        }

        List<KnowledgeChunk> chunks(
            KnowledgeBase base,
            KnowledgeDocument document
        ) {
            return store.listChunks(
                TENANT, WORKSPACE, base.kbId(), document.documentId(),
                null, null, 1000);
        }

        KnowledgeIngestionWorker worker(
            DocumentParser parser,
            String workerId,
            int batchSize,
            long leaseTtlMs
        ) {
            return new KnowledgeIngestionWorker(
                store, parser, new ParentChildChunker(),
                new KnowledgeIndexer(
                    searchIndex, new ContractEmbeddingClient(), new KnowledgeTokenizer()),
                KnowledgeParseLimits.defaults(), CLOCK,
                20, leaseTtlMs, batchSize, workerId);
        }
    }
}
