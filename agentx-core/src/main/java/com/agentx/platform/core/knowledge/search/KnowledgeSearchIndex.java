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
}
