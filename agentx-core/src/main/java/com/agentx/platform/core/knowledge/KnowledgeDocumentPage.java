package com.agentx.platform.core.knowledge;

import java.util.List;

public record KnowledgeDocumentPage(List<KnowledgeDocument> items, String nextCursor) {
}
