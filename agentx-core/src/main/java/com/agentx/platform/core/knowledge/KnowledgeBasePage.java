package com.agentx.platform.core.knowledge;

import java.util.List;

public record KnowledgeBasePage(List<KnowledgeBase> items, String nextCursor) {
}
