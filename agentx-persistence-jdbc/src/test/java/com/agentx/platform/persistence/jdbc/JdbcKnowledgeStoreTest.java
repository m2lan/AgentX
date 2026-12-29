package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.knowledge.DocumentStatus;
import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeBaseStatus;
import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.KnowledgeText;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcKnowledgeStoreTest {

    private static final Instant NOW = Instant.now();

    @Test
    void sqliteRestartPreservesRawDocumentChunksAndConfiguration(@TempDir Path directory) {
        String url = "jdbc:sqlite:" + directory.resolve("knowledge.db").toAbsolutePath()
            .toString().replace('\\', '/');
        Env first = env(new DriverManagerDataSource(url));
        KnowledgeBase base = base("kb_sqlite", "orders", "manager");
        first.store().insertBase(base);
        byte[] raw = "订单状态说明".getBytes(StandardCharsets.UTF_8);
        KnowledgeDocument document = document("doc_sqlite", base, raw, DocumentStatus.PENDING);
        first.store().insertDocument(document);
        KnowledgeChunk chunk = chunk(
            "chk_sqlite", base, document, 0, "订单状态说明", true);
        first.store().replaceChunks(document.documentId(), List.of(chunk));

        Env reopened = env(new DriverManagerDataSource(url));
        KnowledgeBase loaded = reopened.store()
            .findBase("tenant-a", "workspace-1", "kb_sqlite").orElseThrow();
        assertEquals(List.of("manager"), loaded.allowedRoles());
        assertEquals(KnowledgeChunkConfig.defaults(), loaded.chunkConfig());
        KnowledgeDocument loadedDocument = reopened.store().findDocument(
            "tenant-a", "workspace-1", "kb_sqlite", "doc_sqlite").orElseThrow();
        assertEquals("订单状态说明",
            new String(loadedDocument.rawContent(), StandardCharsets.UTF_8));
        assertEquals("doc_sqlite", loadedDocument.documentId());
        List<KnowledgeChunk> chunks = reopened.store().listChunks(
            "tenant-a", "workspace-1", "kb_sqlite", "doc_sqlite",
            null, null, 100);
        assertEquals(1, chunks.size());
        assertEquals("订单状态说明", chunks.get(0).content());
        assertEquals(true, chunks.get(0).enabled());
    }

    @Test
    void concurrentH2RevisionUpdatesAllowExactlyOneWinner() throws Exception {
        Env env = env(h2());
        KnowledgeBase original = base("kb_revision", "orders", null);
        env.store().insertBase(original);
        KnowledgeBase left = changedBase(original, "left");
        KnowledgeBase right = changedBase(original, "right");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<String> first = pool.submit(() -> {
                start.await();
                return updateOutcome(env.store(), left, original.revision());
            });
            Future<String> second = pool.submit(() -> {
                start.await();
                return updateOutcome(env.store(), right, original.revision());
            });
            start.countDown();
            List<String> outcomes = List.of(
                first.get(15, TimeUnit.SECONDS),
                second.get(15, TimeUnit.SECONDS));
            assertEquals(1, outcomes.stream().filter("updated"::equals).count());
            assertEquals(1, outcomes.stream().filter("conflict"::equals).count());
        } finally {
            pool.shutdownNow();
        }
        KnowledgeBase loaded = env.store()
            .findBase("tenant-a", "workspace-1", "kb_revision").orElseThrow();
        assertEquals(2, loaded.revision());
        assertTrue(List.of("left", "right").contains(loaded.name()));
    }

    @Test
    void concurrentH2LeaseClaimsOwnEachDocumentOnceAndExpiredLeasesRecover()
        throws Exception {
        Env env = env(h2());
        KnowledgeBase base = base("kb_lease", "orders", null);
        env.store().insertBase(base);
        List<String> documentIds = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            KnowledgeDocument document = document(
                "doc_lease_" + i, base,
                ("document " + i).getBytes(StandardCharsets.UTF_8),
                DocumentStatus.PENDING);
            env.store().insertDocument(document);
            documentIds.add(document.documentId());
        }
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<List<KnowledgeDocument>> first = pool.submit(() -> {
                start.await();
                return env.store().claimPendingDocuments(
                    "worker-a", NOW, NOW.plusSeconds(30), 10);
            });
            Future<List<KnowledgeDocument>> second = pool.submit(() -> {
                start.await();
                return env.store().claimPendingDocuments(
                    "worker-b", NOW, NOW.plusSeconds(30), 10);
            });
            start.countDown();
            List<KnowledgeDocument> claimed = new ArrayList<>(first.get(20, TimeUnit.SECONDS));
            claimed.addAll(second.get(20, TimeUnit.SECONDS));
            assertEquals(6, claimed.size());
            assertEquals(6, claimed.stream().map(KnowledgeDocument::documentId)
                .distinct().count());
            assertTrue(claimed.stream().allMatch(document ->
                document.status() == DocumentStatus.PARSING
                    && document.attemptCount() == 1
                    && document.leaseOwner() != null));
            assertEquals(0, env.store().claimPendingDocuments(
                "worker-c", NOW.plusSeconds(1), NOW.plusSeconds(40), 10).size());

            List<KnowledgeDocument> recovered = env.store().claimPendingDocuments(
                "worker-c", NOW.plusSeconds(31), NOW.plusSeconds(60), 10);
            assertEquals(6, recovered.size());
            assertTrue(recovered.stream().allMatch(document ->
                document.attemptCount() == 2
                    && "worker-c".equals(document.leaseOwner())));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void chunkMutationsUseConditionalScopeAndReturnNotFoundForForeignScope() {
        Env env = env(h2());
        KnowledgeBase base = base("kb_mutation", "orders", null);
        env.store().insertBase(base);
        KnowledgeDocument document = document(
            "doc_mutation", base, "content".getBytes(StandardCharsets.UTF_8),
            DocumentStatus.PENDING);
        env.store().insertDocument(document);
        KnowledgeChunk chunk = chunk("chk_mutation", base, document, 0, "content", true);
        env.store().replaceChunks(document.documentId(), List.of(chunk));

        var disabled = env.store().updateChunkEnabled(
            "tenant-a", "workspace-1", "kb_mutation", "doc_mutation", "chk_mutation",
            false, NOW);
        assertEquals(false, disabled.orElseThrow().enabled());
        var edited = env.store().updateChunkContent(
            "tenant-a", "workspace-1", "kb_mutation", "doc_mutation", "chk_mutation",
            "edited", KnowledgeText.sha256Hex("edited"), 2, NOW);
        assertEquals("edited", edited.orElseThrow().content());
        assertTrue(env.store().updateChunkEnabled(
            "tenant-b", "workspace-1", "kb_mutation", "doc_mutation", "chk_mutation",
            true, NOW).isEmpty());
        PlatformException duplicate = assertThrows(PlatformException.class, () ->
            env.store().insertDocument(document("doc_duplicate", base,
                "content".getBytes(StandardCharsets.UTF_8), DocumentStatus.PENDING)));
        assertEquals(PlatformException.Code.CONFLICT, duplicate.code());
    }

    @Test
    void replaceChunksForWorkerFencesLeaseOwnerAndIndexingStatus() {
        Env env = env(h2());
        KnowledgeBase base = base("kb_fence", "orders", null);
        env.store().insertBase(base);
        KnowledgeDocument document = document(
            "doc_fence", base, "content".getBytes(StandardCharsets.UTF_8),
            DocumentStatus.PENDING);
        env.store().insertDocument(document);
        KnowledgeChunk original = chunk("chk_orig", base, document, 0, "original", true);
        env.store().replaceChunks(document.documentId(), List.of(original));
        KnowledgeChunk replacement = chunk("chk_new", base, document, 0, "new", true);

        assertEquals(false, env.store().replaceChunksForWorker(
            document.documentId(), "worker-a", List.of(replacement), NOW));

        List<KnowledgeDocument> claimed = env.store().claimPendingDocuments(
            "worker-a", NOW, NOW.plusSeconds(30), 10);
        assertEquals(1, claimed.size());
        assertEquals(false, env.store().replaceChunksForWorker(
            document.documentId(), "worker-a", List.of(replacement), NOW));

        assertEquals(true, env.store().transitionDocument(
            document.documentId(), "worker-a",
            DocumentStatus.PARSING, DocumentStatus.CHUNKING, NOW));
        assertEquals(true, env.store().transitionDocument(
            document.documentId(), "worker-a",
            DocumentStatus.CHUNKING, DocumentStatus.INDEXING, NOW));
        assertEquals(false, env.store().replaceChunksForWorker(
            document.documentId(), "worker-b", List.of(replacement), NOW));
        assertEquals(List.of("chk_orig"), env.store().listChunks(
            "tenant-a", "workspace-1", "kb_fence", "doc_fence", null, null, 10)
            .stream().map(KnowledgeChunk::chunkId).toList());

        assertEquals(true, env.store().replaceChunksForWorker(
            document.documentId(), "worker-a", List.of(replacement), NOW));
        assertEquals(List.of("chk_new"), env.store().listChunks(
            "tenant-a", "workspace-1", "kb_fence", "doc_fence", null, null, 10)
            .stream().map(KnowledgeChunk::chunkId).toList());
    }

    private Env env(DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(
            dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        return new Env(new JdbcKnowledgeStore(
            jdbc, transactions, JsonMapper.builder().build()));
    }

    private static DataSource h2() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:knowledge_store_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private static KnowledgeBase base(String kbId, String name, String role) {
        return new KnowledgeBase(
            "tenant-a", "workspace-1", kbId, name, "description",
            KnowledgeBaseStatus.ACTIVE, KnowledgeChunkConfig.defaults(),
            role == null ? List.of() : List.of(role), "contract-embedding",
            1, NOW, "admin", NOW, "admin");
    }

    private static KnowledgeBase changedBase(KnowledgeBase original, String name) {
        return new KnowledgeBase(
            original.tenantId(), original.workspaceId(), original.kbId(), name,
            original.description(), original.status(), original.chunkConfig(),
            original.allowedRoles(), original.embeddingModel(),
            original.revision() + 1, original.createdAt(), original.createdBy(),
            NOW.plusSeconds(1), "admin");
    }

    private static String updateOutcome(
        JdbcKnowledgeStore store,
        KnowledgeBase candidate,
        long expectedRevision
    ) {
        try {
            store.updateBase(candidate, expectedRevision);
            return "updated";
        } catch (PlatformException conflict) {
            return conflict.code() == PlatformException.Code.CONFLICT
                ? "conflict" : "other";
        }
    }

    private static KnowledgeDocument document(
        String documentId,
        KnowledgeBase base,
        byte[] raw,
        DocumentStatus status
    ) {
        return new KnowledgeDocument(
            documentId, base.tenantId(), base.workspaceId(), base.kbId(),
            documentId + ".md", "text/markdown", raw.length,
            KnowledgeText.sha256Hex(raw), raw, status, null, null, null, 0,
            NOW, NOW, null);
    }

    private static KnowledgeChunk chunk(
        String chunkId,
        KnowledgeBase base,
        KnowledgeDocument document,
        int index,
        String content,
        boolean enabled
    ) {
        return new KnowledgeChunk(
            chunkId, base.tenantId(), base.workspaceId(), base.kbId(),
            document.documentId(), null, index, "Orders", "line:1",
            content, KnowledgeText.estimateTokens(content), enabled,
            KnowledgeText.sha256Hex(content), NOW, NOW);
    }

    private record Env(JdbcKnowledgeStore store) {
    }
}
