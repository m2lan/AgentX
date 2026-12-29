package com.agentx.platform.core.knowledge;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence port for knowledge bases, source documents and structured chunks.
 * Every lookup is scoped by tenant/workspace and never trusts a bare kbId.
 */
public interface KnowledgeStore {

    void insertBase(KnowledgeBase base);

    Optional<KnowledgeBase> findBase(
        String tenantId,
        String workspaceId,
        String kbId
    );

    List<KnowledgeBase> listBases(
        String tenantId,
        String workspaceId,
        KnowledgeBaseCursor after,
        int limit
    );

    /**
     * Conditional revision update. Returns the row with revision incremented by
     * one, or throws a conflict PlatformException when another writer won.
     */
    KnowledgeBase updateBase(KnowledgeBase base, long expectedRevision);

    void insertDocument(KnowledgeDocument document);

    Optional<KnowledgeDocument> findDocument(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId
    );

    Optional<KnowledgeDocument> findDocumentBySha(
        String tenantId,
        String workspaceId,
        String kbId,
        String contentSha256
    );

    List<KnowledgeDocument> listDocuments(
        String tenantId,
        String workspaceId,
        String kbId,
        KnowledgeDocumentCursor after,
        int limit
    );

    /**
     * Moves a FAILED or READY document back to PENDING for retry/re-index.
     * Returns false when the current status does not allow the reset.
     */
    boolean resetDocumentForIngestion(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        Instant now
    );

    /**
     * Claims PENDING documents or documents whose worker lease expired, oldest
     * first. Each candidate is moved with a conditional UPDATE to PARSING,
     * increments attempt_count and receives the supplied lease.
     */
    List<KnowledgeDocument> claimPendingDocuments(
        String workerId,
        Instant now,
        Instant leaseExpiresAt,
        int limit
    );

    boolean transitionDocument(
        String documentId,
        String workerId,
        DocumentStatus expected,
        DocumentStatus target,
        Instant now
    );

    boolean renewDocumentLease(
        String documentId,
        String workerId,
        Instant now,
        Instant leaseExpiresAt
    );

    boolean finishDocument(
        String documentId,
        String workerId,
        Instant now
    );

    boolean failDocument(
        String documentId,
        String workerId,
        String errorCode,
        Instant now
    );

    /**
     * Replaces a document's chunks in one transaction. The document id and
     * scope inside every chunk identify the parent document.
     */
    void replaceChunks(String documentId, List<KnowledgeChunk> chunks);

    /**
     * Replaces a document's chunks in one transaction only while the caller
     * still owns the active lease in INDEXING status. Returns false if the
     * lease was lost or the document moved out of INDEXING.
     */
    boolean replaceChunksForWorker(
        String documentId,
        String workerId,
        List<KnowledgeChunk> chunks,
        Instant now
    );

    Optional<KnowledgeChunk> findChunk(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId
    );

    List<KnowledgeChunk> listChunks(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        Boolean enabled,
        KnowledgeChunkCursor after,
        int limit
    );

    Optional<KnowledgeChunk> updateChunkEnabled(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId,
        boolean enabled,
        Instant now
    );

    Optional<KnowledgeChunk> updateChunkContent(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId,
        String content,
        String contentSha256,
        int tokenEstimate,
        Instant now
    );
}
