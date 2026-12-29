package com.agentx.platform.core.knowledge.search;

import java.util.List;

public record KnowledgeSearchResult(
    List<KnowledgeSearchHit> hits,
    int contextChars
) {

    public KnowledgeSearchResult {
        hits = hits == null ? List.of() : List.copyOf(hits);
    }
}
