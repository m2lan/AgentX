package com.agentx.platform.core.knowledge.search;

/**
 * Bounded retrieval parameters persisted in a published Agent version.
 */
public record KnowledgeSearchOptions(
    int topK,
    double minScore,
    int maxContextChars,
    int rrfK,
    int maxCandidates,
    int maxRerankCandidates
) {

    public KnowledgeSearchOptions {
        if (topK < 1 || topK > 20) {
            throw new IllegalArgumentException("topK must be between 1 and 20");
        }
        if (!Double.isFinite(minScore) || minScore < 0.0 || minScore > 1.0) {
            throw new IllegalArgumentException("minScore must be between 0 and 1");
        }
        if (maxContextChars < 256 || maxContextChars > 20_000) {
            throw new IllegalArgumentException(
                "maxContextChars must be between 256 and 20000");
        }
        if (rrfK < 1 || rrfK > 1_000) {
            throw new IllegalArgumentException("rrfK must be between 1 and 1000");
        }
        if (maxCandidates < 1 || maxCandidates > 20_000) {
            throw new IllegalArgumentException(
                "maxCandidates must be between 1 and 20000");
        }
        if (maxRerankCandidates < 1 || maxRerankCandidates > 256) {
            throw new IllegalArgumentException(
                "maxRerankCandidates must be between 1 and 256");
        }
    }

    public static KnowledgeSearchOptions defaults() {
        return new KnowledgeSearchOptions(5, 0.0, 4_000, 60, 5_000, 50);
    }
}
