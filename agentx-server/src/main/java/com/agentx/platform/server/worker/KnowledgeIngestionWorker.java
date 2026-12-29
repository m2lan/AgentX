package com.agentx.platform.server.worker;

import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.KnowledgeStore;
import com.agentx.platform.knowledge.chunk.ParentChildChunker;
import com.agentx.platform.knowledge.parse.DocumentParseInput;
import com.agentx.platform.knowledge.parse.DocumentParser;
import com.agentx.platform.knowledge.parse.KnowledgeParseErrorCode;
import com.agentx.platform.knowledge.parse.KnowledgeParseException;
import com.agentx.platform.knowledge.parse.KnowledgeParseLimits;
import com.agentx.platform.knowledge.parse.ParsedDocument;
import com.agentx.platform.knowledge.search.KnowledgeIndexer;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Lease-based asynchronous document ingestion worker.
 *
 * <p>States advance through PARSING -> CHUNKING -> INDEXING -> READY. Every
 * transition is fenced by the document lease owner, so two replicas can never
 * process the same document concurrently. Failures store only a fixed safe
 * error code; parser exceptions and document text never enter logs or the
 * database error column.</p>
 */
public class KnowledgeIngestionWorker {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIngestionWorker.class);

    private final KnowledgeStore store;
    private final DocumentParser parser;
    private final ParentChildChunker chunker;
    private final KnowledgeIndexer indexer;
    private final KnowledgeParseLimits limits;
    private final Clock clock;
    private final long pollIntervalMs;
    private final long leaseTtlMs;
    private final int batchSize;
    private final String workerId;
    private final ScheduledExecutorService scheduler;
    private volatile ScheduledFuture<?> scheduled;

    public KnowledgeIngestionWorker(
        KnowledgeStore store,
        DocumentParser parser,
        ParentChildChunker chunker,
        KnowledgeParseLimits limits,
        Clock clock,
        long pollIntervalMs,
        long leaseTtlMs,
        int batchSize
    ) {
        this(store, parser, chunker, null, limits, clock, pollIntervalMs, leaseTtlMs, batchSize,
            "knowledge-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
    }

    public KnowledgeIngestionWorker(
        KnowledgeStore store,
        DocumentParser parser,
        ParentChildChunker chunker,
        KnowledgeIndexer indexer,
        KnowledgeParseLimits limits,
        Clock clock,
        long pollIntervalMs,
        long leaseTtlMs,
        int batchSize
    ) {
        this(store, parser, chunker, indexer, limits, clock,
            pollIntervalMs, leaseTtlMs, batchSize,
            "knowledge-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
    }

    KnowledgeIngestionWorker(
        KnowledgeStore store,
        DocumentParser parser,
        ParentChildChunker chunker,
        KnowledgeParseLimits limits,
        Clock clock,
        long pollIntervalMs,
        long leaseTtlMs,
        int batchSize,
        String workerId
    ) {
        this(store, parser, chunker, null, limits, clock,
            pollIntervalMs, leaseTtlMs, batchSize, workerId);
    }

    KnowledgeIngestionWorker(
        KnowledgeStore store,
        DocumentParser parser,
        ParentChildChunker chunker,
        KnowledgeIndexer indexer,
        KnowledgeParseLimits limits,
        Clock clock,
        long pollIntervalMs,
        long leaseTtlMs,
        int batchSize,
        String workerId
    ) {
        if (pollIntervalMs < 20) {
            throw new IllegalArgumentException("Knowledge poll interval must be at least 20ms");
        }
        if (leaseTtlMs < pollIntervalMs * 2) {
            throw new IllegalArgumentException(
                "Knowledge lease TTL must be at least two poll intervals");
        }
        if (batchSize < 1 || batchSize > 100) {
            throw new IllegalArgumentException("Knowledge batch size must be between 1 and 100");
        }
        this.store = Objects.requireNonNull(store, "store");
        this.parser = Objects.requireNonNull(parser, "parser");
        this.chunker = Objects.requireNonNull(chunker, "chunker");
        this.indexer = indexer;
        this.limits = Objects.requireNonNull(limits, "limits");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.pollIntervalMs = pollIntervalMs;
        this.leaseTtlMs = leaseTtlMs;
        this.batchSize = batchSize;
        this.workerId = Objects.requireNonNull(workerId, "workerId");
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "agentx-knowledge-ingestion");
            thread.setDaemon(true);
            return thread;
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    void onReady() {
        if (scheduled == null) {
            scheduled = scheduler.scheduleWithFixedDelay(
                this::pollSafely, pollIntervalMs, pollIntervalMs, TimeUnit.MILLISECONDS);
        }
    }

    @PreDestroy
    void stop() {
        ScheduledFuture<?> active = scheduled;
        if (active != null) {
            active.cancel(false);
        }
        scheduler.shutdownNow();
    }

    private void pollSafely() {
        try {
            processAvailable();
        } catch (RuntimeException failure) {
            log.warn("Knowledge ingestion poll failed ({})",
                failure.getClass().getSimpleName());
        }
    }

    /**
     * Claims and processes one bounded batch. Package-visible for deterministic
     * concurrency and restart tests.
     */
    int processAvailable() {
        Instant now = clock.instant();
        List<KnowledgeDocument> claimed = store.claimPendingDocuments(
            workerId, now, now.plusMillis(leaseTtlMs), batchSize);
        int completed = 0;
        for (KnowledgeDocument document : claimed) {
            if (process(document)) {
                completed++;
            }
        }
        return completed;
    }

    String workerId() {
        return workerId;
    }

    private boolean process(KnowledgeDocument document) {
        String errorCode = null;
        try {
            KnowledgeBase base = store.findBase(
                    document.tenantId(), document.workspaceId(), document.kbId())
                .orElseThrow(() -> new KnowledgeParseException(
                    KnowledgeParseErrorCode.INVALID_FORMAT));
            byte[] raw = document.rawContent();
            ParsedDocument parsed = parser.parse(
                new DocumentParseInput(document.filename(), document.mimeType(), raw),
                limits);
            if (!store.renewDocumentLease(
                document.documentId(), workerId, clock.instant(),
                clock.instant().plusMillis(leaseTtlMs))) {
                log.warn("Knowledge document {} lost its lease after parsing",
                    document.documentId());
                return false;
            }
            if (!store.transitionDocument(
                document.documentId(), workerId,
                com.agentx.platform.core.knowledge.DocumentStatus.PARSING,
                com.agentx.platform.core.knowledge.DocumentStatus.CHUNKING,
                clock.instant())) {
                log.warn("Knowledge document {} lost its lease before chunking",
                    document.documentId());
                return false;
            }
            List<KnowledgeChunk> chunks = chunker.chunk(
                document.tenantId(), document.workspaceId(), document.kbId(),
                document.documentId(), parsed, base.chunkConfig(), limits, clock.instant());
            if (!store.transitionDocument(
                document.documentId(), workerId,
                com.agentx.platform.core.knowledge.DocumentStatus.CHUNKING,
                com.agentx.platform.core.knowledge.DocumentStatus.INDEXING,
                clock.instant())) {
                log.warn("Knowledge document {} lost its lease before indexing",
                    document.documentId());
                return false;
            }
            if (!store.replaceChunksForWorker(
                document.documentId(), workerId, chunks, clock.instant())) {
                log.warn("Knowledge document {} lost its lease before writing chunks",
                    document.documentId());
                return false;
            }
            if (indexer != null) {
                int indexed = indexer.indexDocument(
                    base, document, chunks, clock.instant(), () -> {
                        Instant renewAt = clock.instant();
                        return store.renewDocumentLease(
                            document.documentId(), workerId, renewAt,
                            renewAt.plusMillis(leaseTtlMs));
                    });
                if (indexed < 0) {
                    log.warn("Knowledge document {} lost its lease during indexing",
                        document.documentId());
                    return false;
                }
            }
            boolean finished = store.finishDocument(
                document.documentId(), workerId, clock.instant());
            if (finished) {
                log.info("Knowledge document {} indexed with {} chunks",
                    document.documentId(), chunks.size());
            } else {
                log.warn("Knowledge document {} lost its lease before completion",
                    document.documentId());
            }
            return finished;
        } catch (KnowledgeParseException safe) {
            errorCode = safe.code().name();
        } catch (RuntimeException unexpected) {
            errorCode = "INDEX_FAILED";
            log.warn("Knowledge document {} ingestion failed ({})",
                document.documentId(), unexpected.getClass().getSimpleName());
        }
        boolean failed = store.failDocument(
            document.documentId(), workerId, errorCode, clock.instant());
        if (failed) {
            log.warn("Knowledge document {} failed with {}", document.documentId(), errorCode);
        } else {
            log.warn("Knowledge document {} could not record failure {}; lease may be lost",
                document.documentId(), errorCode);
        }
        return false;
    }
}
