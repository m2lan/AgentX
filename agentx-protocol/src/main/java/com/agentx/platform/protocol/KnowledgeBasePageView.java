package com.agentx.platform.protocol;

import java.util.List;

public record KnowledgeBasePageView(
    List<KnowledgeBaseView> items,
    String nextCursor
) {
}
