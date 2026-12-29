package com.agentx.platform.knowledge.search;

import com.agentx.platform.core.runtime.AgentRunConfiguration;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;

import java.util.List;
import java.util.Objects;

/**
 * Per-Run provider for the platform built-in knowledge tool. An unmanaged Run
 * or a version with no knowledge binding receives no knowledge tool.
 */
public final class KnowledgeSearchToolProvider implements ReadOnlyToolProvider {

    private final KnowledgeHybridSearcher searcher;

    public KnowledgeSearchToolProvider(KnowledgeHybridSearcher searcher) {
        this.searcher = Objects.requireNonNull(searcher, "searcher");
    }

    @Override
    public List<ReadOnlyTool> toolsFor(RuntimeRequest request) {
        if (request == null) {
            return List.of();
        }
        AgentRunConfiguration configuration = request.agentConfig();
        if (configuration == null || configuration.knowledgeBaseIds().isEmpty()) {
            return List.of();
        }
        return List.of(new KnowledgeSearchTool(
            searcher,
            configuration.knowledgeBaseIds().stream().sorted().toList(),
            configuration.knowledgeSearchOptions()));
    }
}
