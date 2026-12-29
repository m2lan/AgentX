package com.agentx.platform.protocol;

import java.util.List;

public record KnowledgeSearchTestView(
    List<KnowledgeSearchHitView> hits,
    int contextChars
) {
}
