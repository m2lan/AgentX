package com.agentx.platform.core.knowledge.search;

import java.time.Instant;
import java.util.List;

/**
 * Retrieval index port. Implementations must push tenant, workspace, kbIds,
 * role intersection, ACTIVE base, READY document and enabled chunk predicates
 * into the candidate SQL before returning rows for scoring.
 */
public interface KnowledgeSearchIndex {

    void replaceDocumentIndex(String documentId, List<KnowledgeChunkIndexEntry> entries);

    void upsertChunkIndex(KnowledgeChunkIndexEntry entry);

    void deleteDocumentIndex(String documentId);

    void deleteChunkIndex(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId
    );

    void updateChunkEnabled(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId,
        boolean enabled,
        Instant now
    );

    List<KnowledgeSearchCandidate> findCandidates(
        KnowledgeSearchScope scope,
        String embeddingModel,
        int dimensions,
        int limit
    );

    /**
     * Query-aware candidate recall. Indexes that can push vector and lexical
     * Top-K selection into their storage (for example PostgreSQL pgvector +
     * tsvector) return the authorized union of both routes. The hybrid engine
     * remains responsible for BM25/vector scoring, RRF fusion, reranking and
     * parent-context budgeting.
     *
     * <p>The default keeps the historical full candidate-set behavior for
     * jdbc/SQLite/H2: it delegates to {@link #findCandidates(KnowledgeSearchScope,
     * String, int, int)} with the larger Top-K bound, so a caller passing
     * {@code maxCandidates} for both routes observes exactly the same result
     * set as before.</p>
     */
    default List<KnowledgeSearchCandidate> findCandidates(
        KnowledgeSearchScope scope,
        String embeddingModel,
        int dimensions,
        float[] queryVector,
        List<String> queryTerms,
        int vectorTopK,
        int lexicalTopK
    ) {
        return findCandidates(
            scope, embeddingModel, dimensions, Math.max(vectorTopK, lexicalTopK));
    }
}
