package com.agentx.platform.protocol;

import java.util.List;

public record KnowledgeChunkPageView(
    List<KnowledgeChunkView> items,
    String nextCursor
) {
}
