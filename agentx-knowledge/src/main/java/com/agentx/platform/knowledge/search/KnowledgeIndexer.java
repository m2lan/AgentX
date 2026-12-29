package com.agentx.platform.knowledge.search;

import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.search.KnowledgeChunkIndexEntry;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;
import com.agentx.platform.core.model.EmbeddingClient;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Builds and refreshes vector/term indexes for child chunks. Parent chunks are
 * stored as context carriers and are deliberately not searchable candidates;
 * the hybrid engine backfills their content after retrieval.
 */
public final class KnowledgeIndexer {

    private final KnowledgeSearchIndex index;
    private final EmbeddingClient embeddings;
    private final KnowledgeTokenizer tokenizer;

    public KnowledgeIndexer(
        KnowledgeSearchIndex index,
        EmbeddingClient embeddings,
        KnowledgeTokenizer tokenizer
    ) {
        this.index = Objects.requireNonNull(index, "index");
        this.embeddings = Objects.requireNonNull(embeddings, "embeddings");
        this.tokenizer = Objects.requireNonNull(tokenizer, "tokenizer");
    }

    /**
     * Replaces the whole document index with entries for enabled child chunks.
     */
    public int indexDocument(
        KnowledgeBase base,
        KnowledgeDocument document,
        List<KnowledgeChunk> chunks,
        Instant now
    ) {
        List<KnowledgeChunk> children = chunks.stream()
            .filter(chunk -> chunk.parentChunkId() != null)
            .toList();
        if (children.isEmpty()) {
            index.deleteDocumentIndex(document.documentId());
            return 0;
        }
        List<String> texts = children.stream().map(KnowledgeChunk::content).toList();
        List<float[]> vectors = embeddings.embed(texts);
        if (vectors.size() != children.size()) {
            throw new IllegalStateException(
                "Embedding provider returned a mismatched vector count");
        }
        List<KnowledgeChunkIndexEntry> entries = new ArrayList<>(children.size());
        for (int i = 0; i < children.size(); i++) {
            KnowledgeChunk chunk = children.get(i);
            entries.add(entry(chunk, normalized(vectors.get(i)), now));
        }
        index.replaceDocumentIndex(document.documentId(), entries);
        return entries.size();
    }

    /**
     * Recomputes one chunk's index. A parent or disabled chunk is removed from
     * the searchable index instead of being silently left stale.
     */
    public boolean reindexChunk(KnowledgeChunk chunk, Instant now) {
        if (chunk.parentChunkId() == null || !chunk.enabled()) {
            index.deleteChunkIndex(
                chunk.tenantId(), chunk.workspaceId(), chunk.kbId(),
                chunk.documentId(), chunk.chunkId());
            return false;
        }
        float[] vector = embeddings.embed(chunk.content());
        index.upsertChunkIndex(entry(chunk, normalized(vector), now));
        return true;
    }

    private KnowledgeChunkIndexEntry entry(
        KnowledgeChunk chunk,
        float[] vector,
        Instant now
    ) {
        return new KnowledgeChunkIndexEntry(
            chunk.chunkId(),
            chunk.tenantId(),
            chunk.workspaceId(),
            chunk.kbId(),
            chunk.documentId(),
            chunk.enabled(),
            embeddings.model(),
            embeddings.dimensions(),
            vector,
            tokenizer.tokenCount(chunk.content()),
            tokenizer.termCounts(chunk.content()),
            chunk.contentSha256(),
            now);
    }

    private static float[] normalized(float[] vector) {
        if (vector == null || vector.length == 0) {
            throw new IllegalStateException("Embedding provider returned an empty vector");
        }
        double norm = 0;
        for (float value : vector) {
            if (!Float.isFinite(value)) {
                throw new IllegalStateException(
                    "Embedding provider returned a non-finite value");
            }
            norm += value * value;
        }
        if (norm == 0) {
            return vector.clone();
        }
        float[] clone = vector.clone();
        float inverse = (float) (1.0 / Math.sqrt(norm));
        for (int i = 0; i < clone.length; i++) {
            clone[i] *= inverse;
        }
        return clone;
    }
}
