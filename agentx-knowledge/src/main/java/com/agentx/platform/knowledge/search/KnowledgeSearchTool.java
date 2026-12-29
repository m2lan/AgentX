package com.agentx.platform.knowledge.search;

import com.agentx.platform.core.knowledge.search.KnowledgeSearchHit;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchOptions;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchResult;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.RetrievalCitationSource;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Platform built-in read-only Agentic RAG tool. It is created per Run from the
 * pinned Agent version, binds tenant/workspace/roles/kbIds on the server, and
 * accepts only a natural-language query from the model. Any model-supplied
 * tenantId, workspaceId, kbId, kbIds or roles field is ignored.
 */
public final class KnowledgeSearchTool implements ReadOnlyTool, RetrievalCitationSource {

    public static final String NAME = "knowledge_search";
    private static final int MAX_QUERY_CHARS = 2_000;

    private final KnowledgeHybridSearcher searcher;
    private final List<String> kbIds;
    private final KnowledgeSearchOptions options;
    private final ObjectMapper json = JsonMapper.builder().build();
    private final Map<String, List<RetrievalCitation>> citations =
        new ConcurrentHashMap<>();

    public KnowledgeSearchTool(
        KnowledgeHybridSearcher searcher,
        List<String> kbIds,
        KnowledgeSearchOptions options
    ) {
        this.searcher = Objects.requireNonNull(searcher, "searcher");
        this.kbIds = kbIds == null ? List.of()
            : kbIds.stream().filter(Objects::nonNull).sorted().distinct().toList();
        this.options = Objects.requireNonNull(options, "options");
    }

    @Override
    public ToolDescriptor descriptor() {
        return new ToolDescriptor(
            NAME,
            "Search the knowledge bases bound to this Agent and return cited evidence.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "query", Map.of(
                        "type", "string",
                        "description", "The search query in natural language.")),
                "required", List.of("query"),
                "additionalProperties", false));
    }

    @Override
    public ToolResult invoke(ToolInvocation invocation) {
        String callId = invocation.callId() == null ? "" : invocation.callId();
        ToolInvocationContext context = invocation.context();
        Object rawQuery = invocation.arguments().get("query");
        String query = rawQuery == null ? "" : String.valueOf(rawQuery).strip();
        if (query.isEmpty() || query.length() > MAX_QUERY_CHARS) {
            citations.put(callId, List.of());
            return ToolResult.failure("Knowledge query is required and must be concise");
        }
        try {
            KnowledgeSearchScope scope = new KnowledgeSearchScope(
                context.tenantId(), context.workspaceId(), context.roles(),
                java.util.Set.copyOf(kbIds));
            KnowledgeSearchResult result = searcher.search(scope, query, options);
            List<RetrievalCitation> evidence = new ArrayList<>(result.hits().size());
            List<Map<String, Object>> modelHits = new ArrayList<>(result.hits().size());
            for (KnowledgeSearchHit hit : result.hits()) {
                RetrievalCitation citation = new RetrievalCitation(
                    hit.kbId(), hit.documentId(), hit.documentName(),
                    hit.chunkId(), hit.parentChunkId(), hit.headingPath(),
                    hit.locator(), hit.score(), hit.excerpt());
                evidence.add(citation);
                Map<String, Object> modelHit = new LinkedHashMap<>();
                modelHit.put("documentName", hit.documentName());
                modelHit.put("headingPath", hit.headingPath());
                modelHit.put("locator", hit.locator());
                modelHit.put("score", hit.score());
                modelHit.put("excerpt", hit.excerpt());
                modelHit.put("context", hit.context());
                modelHits.add(modelHit);
            }
            citations.put(callId, List.copyOf(evidence));
            if (evidence.isEmpty()) {
                return ToolResult.success(
                    "No authorized knowledge matched this query.");
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("query", query);
            payload.put("hits", List.copyOf(modelHits));
            try {
                return ToolResult.success(json.writeValueAsString(payload));
            } catch (RuntimeException unavailable) {
                return ToolResult.failure("Knowledge search result was not serializable");
            }
        } catch (RuntimeException failure) {
            citations.put(callId, List.of());
            return ToolResult.failure("Knowledge search is temporarily unavailable");
        }
    }

    /**
     * Returns {@code null} when this call did not complete a retrieval, and an
     * empty list when it completed but found no authorized content.
     */
    @Override
    public List<RetrievalCitation> drainCitations(String toolCallId) {
        return citations.remove(toolCallId == null ? "" : toolCallId);
    }
}
