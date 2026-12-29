package com.agentx.platform.knowledge.search;

import com.agentx.platform.core.knowledge.search.KnowledgeChunkIndexEntry;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchCandidate;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchOptions;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import com.agentx.platform.core.model.ContractEmbeddingClient;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnowledgeSearchToolTest {

    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");

    @Test
    void modelCannotOverrideTenantWorkspaceRolesOrBoundKnowledgeBases() {
        String content = "订单状态查询说明";
        ContractEmbeddingClient embeddings = new ContractEmbeddingClient();
        KnowledgeTokenizer tokenizer = new KnowledgeTokenizer();
        float[] embedding = embeddings.embed(content);
        KnowledgeSearchCandidate candidate = new KnowledgeSearchCandidate(
            "chunk-1", "parent-1", "tenant-a", "workspace-1", "kb-a", "doc-1",
            "Orders.md", "Orders > Status", "line:10-12", content,
            content, ContractEmbeddingClient.MODEL, embeddings.dimensions(),
            embedding, tokenizer.tokenCount(content), tokenizer.termCounts(content),
            "sha-content", NOW);
        AtomicReference<KnowledgeSearchScope> captured = new AtomicReference<>();
        KnowledgeSearchIndex index = new CapturingIndex(captured, candidate);
        KnowledgeHybridSearcher searcher = new KnowledgeHybridSearcher(
            index, embeddings, tokenizer);
        KnowledgeSearchTool tool = new KnowledgeSearchTool(
            searcher, List.of("kb-a"), KnowledgeSearchOptions.defaults());
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("query", "订单状态");
        arguments.put("kbId", "kb-other");
        arguments.put("kbIds", List.of("kb-other"));
        arguments.put("tenantId", "foreign");
        arguments.put("workspaceId", "foreign-workspace");
        arguments.put("roles", List.of("admin", "platform_admin"));
        ToolInvocation invocation = new ToolInvocation(
            "call-1", "knowledge_search", arguments,
            new ToolInvocationContext(
                "run-1", "sess-1", "tenant-a", "workspace-1",
                "alice", "agent-1", Set.of("employee")));

        ToolResult result = tool.invoke(invocation);

        assertTrue(result.success());
        KnowledgeSearchScope scope = captured.get();
        assertEquals("tenant-a", scope.tenantId());
        assertEquals("workspace-1", scope.workspaceId());
        assertEquals(Set.of("employee"), scope.roles());
        assertEquals(Set.of("kb-a"), scope.kbIds());
        assertTrue(result.content().contains("Orders.md"));
        assertTrue(result.content().contains("line:10-12"));
        assertTrue(result.content().contains("订单状态查询说明"));

        List<RetrievalCitation> citations = tool.drainCitations("call-1");
        assertEquals(1, citations.size());
        RetrievalCitation citation = citations.get(0);
        assertEquals("kb-a", citation.kbId());
        assertEquals("Orders.md", citation.documentName());
        assertEquals("Orders > Status", citation.headingPath());
        assertEquals("line:10-12", citation.locator());
        assertTrue(citation.excerpt().length() <= 300);
        assertNull(tool.drainCitations("call-1"));
    }

    @Test
    void invalidQueryCompletesWithoutCitationsOrUpstreamErrorText() {
        AtomicReference<KnowledgeSearchScope> captured = new AtomicReference<>();
        KnowledgeSearchIndex index = new CapturingIndex(captured, null);
        KnowledgeTokenizer tokenizer = new KnowledgeTokenizer();
        KnowledgeSearchTool tool = new KnowledgeSearchTool(
            new KnowledgeHybridSearcher(
                index, new ContractEmbeddingClient(), tokenizer),
            List.of("kb-a"), KnowledgeSearchOptions.defaults());
        ToolInvocation invocation = new ToolInvocation(
            "call-bad", "knowledge_search", Map.of("query", " "),
            new ToolInvocationContext(
                "run-1", "sess-1", "tenant-a", "workspace-1",
                "alice", "agent-1", Set.of("employee")));

        ToolResult result = tool.invoke(invocation);

        assertEquals(false, result.success());
        assertEquals(List.of(), tool.drainCitations("call-bad"));
        assertNull(captured.get(), "invalid queries never reach retrieval");
    }

    private static final class CapturingIndex implements KnowledgeSearchIndex {

        private final AtomicReference<KnowledgeSearchScope> captured;
        private final KnowledgeSearchCandidate candidate;

        private CapturingIndex(
            AtomicReference<KnowledgeSearchScope> captured,
            KnowledgeSearchCandidate candidate
        ) {
            this.captured = captured;
            this.candidate = candidate;
        }

        @Override
        public List<KnowledgeSearchCandidate> findCandidates(
            KnowledgeSearchScope scope,
            String embeddingModel,
            int dimensions,
            int limit
        ) {
            captured.set(scope);
            return candidate == null ? List.of() : List.of(candidate);
        }

        @Override
        public void replaceDocumentIndex(
            String documentId,
            List<KnowledgeChunkIndexEntry> entries
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void upsertChunkIndex(KnowledgeChunkIndexEntry entry) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deleteDocumentIndex(String documentId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deleteChunkIndex(
            String tenantId, String workspaceId, String kbId,
            String documentId, String chunkId
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void updateChunkEnabled(
            String tenantId, String workspaceId, String kbId,
            String documentId, String chunkId, boolean enabled, Instant now
        ) {
            throw new UnsupportedOperationException();
        }
    }
}
