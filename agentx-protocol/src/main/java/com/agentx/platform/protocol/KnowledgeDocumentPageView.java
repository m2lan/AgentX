package com.agentx.platform.protocol;

import java.util.List;

public record KnowledgeDocumentPageView(
    List<KnowledgeDocumentView> items,
    String nextCursor
) {
}
