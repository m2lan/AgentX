package com.agentx.platform.core.knowledge;

import java.util.List;

public record KnowledgeChunkPage(List<KnowledgeChunk> items, String nextCursor) {
}
