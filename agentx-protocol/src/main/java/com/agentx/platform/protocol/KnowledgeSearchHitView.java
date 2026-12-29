package com.agentx.platform.protocol;

public record KnowledgeSearchHitView(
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
}
