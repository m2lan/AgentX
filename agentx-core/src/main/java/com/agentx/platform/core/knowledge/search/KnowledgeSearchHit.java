package com.agentx.platform.core.knowledge.search;

/**
 * One retrieval hit with bounded plain-text evidence. {@code context} is the
 * deduplicated parent context included under the global character budget.
 */
public record KnowledgeSearchHit(
    String kbId,
    String documentId,
    String documentName,
    String chunkId,
    String parentChunkId,
    String headingPath,
    String locator,
    double bm25Score,
    double vectorScore,
    double rrfScore,
    Double rerankScore,
    String excerpt,
    String context
) {

    public double score() {
        return rerankScore == null ? rrfScore : rerankScore;
    }
}
