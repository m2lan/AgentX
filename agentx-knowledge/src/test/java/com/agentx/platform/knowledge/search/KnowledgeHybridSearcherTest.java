package com.agentx.platform.knowledge.search;

import com.agentx.platform.core.knowledge.search.KnowledgeChunkIndexEntry;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchCandidate;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchHit;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchOptions;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchResult;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import com.agentx.platform.core.model.EmbeddingClient;
import com.agentx.platform.core.model.Reranker;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnowledgeHybridSearcherTest {

    private static final Instant NOW = Instant.parse("2026-12-29T00:00:00Z");
    private static final KnowledgeSearchScope SCOPE = new KnowledgeSearchScope(
        "tenant-a", "workspace-1", Set.of("employee"), Set.of("kb_1"));
    private static final KnowledgeTokenizer TOKENIZER = new KnowledgeTokenizer();

    @Test
    void pureKeywordQueryIsDrivenByBm25AndExactIdentifierWins() {
        List<KnowledgeSearchCandidate> candidates = List.of(
            candidate("chk_1", "doc_1", "Invoice INV-0042 total 100",
                Map.of("inv", 1, "0042", 1), 2, new float[]{0, 1}, "parent-1"),
            candidate("chk_2", "doc_2", "Invoice INV-0043 total 100",
                Map.of("inv", 1, "0043", 1), 2, new float[]{0, 1}, "parent-2"));
        KnowledgeHybridSearcher searcher = new KnowledgeHybridSearcher(
            new StubIndex(candidates), new FixedEmbedding(new float[]{1, 0}),
            TOKENIZER);

        KnowledgeSearchResult result = searcher.search(
            SCOPE, "INV-0042", KnowledgeSearchOptions.defaults());

        assertEquals(2, result.hits().size());
        assertEquals("chk_1", result.hits().get(0).chunkId());
        assertTrue(result.hits().get(0).bm25Score() > result.hits().get(1).bm25Score());
        assertEquals(0.0, result.hits().get(0).vectorScore(), 0.0001);
    }

    @Test
    void semanticRewriteIsDrivenByVectorWhenNoTermMatches() {
        List<KnowledgeSearchCandidate> candidates = List.of(
            candidate("chk_payment", "doc_1", "payment methods and billing instructions",
                Map.of("payment", 1, "methods", 1), 2, new float[]{1, 0}, "parent-1"),
            candidate("chk_weather", "doc_2", "weather forecast for tomorrow",
                Map.of("weather", 1, "forecast", 1), 2, new float[]{0, 1}, "parent-2"));
        KnowledgeHybridSearcher searcher = new KnowledgeHybridSearcher(
            new StubIndex(candidates), new FixedEmbedding(new float[]{1, 0}),
            TOKENIZER);

        KnowledgeSearchResult result = searcher.search(
            SCOPE, "how to pay an invoice", KnowledgeSearchOptions.defaults());

        assertEquals("chk_payment", result.hits().get(0).chunkId());
        assertEquals(0.0, result.hits().get(0).bm25Score(), 0.0001);
        assertTrue(result.hits().get(0).vectorScore() > 0.9);
    }

    @Test
    void rrfFusionPromotesCandidateThatIsStrongInBothRoutes() {
        List<KnowledgeSearchCandidate> candidates = List.of(
            candidate("chk_a", "doc_a", "alpha", Map.of("alpha", 1), 1,
                new float[]{0, 1}, "parent-a"),
            candidate("chk_b", "doc_b", "beta", Map.of("beta", 1), 1,
                new float[]{1, 0}, "parent-b"),
            candidate("chk_c", "doc_c", "alpha gamma", Map.of("alpha", 1, "gamma", 1), 2,
                new float[]{0.8f, 0.6f}, "parent-c"));
        KnowledgeHybridSearcher searcher = new KnowledgeHybridSearcher(
            new StubIndex(candidates), new FixedEmbedding(new float[]{1, 0}),
            TOKENIZER);

        KnowledgeSearchResult result = searcher.search(
            SCOPE, "alpha", KnowledgeSearchOptions.defaults());

        assertEquals("chk_c", result.hits().get(0).chunkId());
        assertTrue(result.hits().get(0).rrfScore() > result.hits().get(1).rrfScore());
    }

    @Test
    void optionalRerankerChangesFinalOrdering() {
        List<KnowledgeSearchCandidate> candidates = List.of(
            candidate("chk_a", "doc_a", "alpha A", Map.of("alpha", 1), 1,
                new float[]{1, 0}, "parent-a"),
            candidate("chk_b", "doc_b", "alpha B", Map.of("alpha", 1), 2,
                new float[]{0.9f, 0.1f}, "parent-b"));
        KnowledgeTokenizer tokenizer = new KnowledgeTokenizer();
        KnowledgeHybridSearcher without = new KnowledgeHybridSearcher(
            new StubIndex(candidates), new FixedEmbedding(new float[]{1, 0}), tokenizer);
        KnowledgeHybridSearcher with = new KnowledgeHybridSearcher(
            new StubIndex(candidates), new FixedEmbedding(new float[]{1, 0}), tokenizer,
            new Reranker() {
                @Override
                public String model() {
                    return "test-rerank";
                }

                @Override
                public List<Double> rerank(String query, List<String> texts) {
                    return texts.stream()
                        .map(text -> text.equals("alpha B") ? 0.95 : 0.1).toList();
                }
            });

        KnowledgeSearchResult plain = without.search(
            SCOPE, "alpha", KnowledgeSearchOptions.defaults());
        KnowledgeSearchResult reranked = with.search(
            SCOPE, "alpha", KnowledgeSearchOptions.defaults());

        assertEquals("chk_a", plain.hits().get(0).chunkId());
        assertEquals("chk_b", reranked.hits().get(0).chunkId());
        assertEquals(0.95, reranked.hits().get(0).score(), 0.0001);
        assertEquals("chk_a", reranked.hits().get(1).chunkId());
    }

    @Test
    void parentContextsAreDeduplicatedAndBudgeted() {
        List<KnowledgeSearchCandidate> candidates = List.of(
            candidateWithParent("chk_1", "doc_1", "alpha first", "P".repeat(500),
                Map.of("alpha", 1), 2, new float[]{1, 0}, "parent-1"),
            candidateWithParent("chk_2", "doc_1", "alpha second", "P".repeat(500),
                Map.of("alpha", 1), 2, new float[]{1, 0}, "parent-1"),
            candidateWithParent("chk_3", "doc_2", "alpha third", "Q".repeat(100),
                Map.of("alpha", 1), 2, new float[]{1, 0}, "parent-2"));
        KnowledgeHybridSearcher searcher = new KnowledgeHybridSearcher(
            new StubIndex(candidates), new FixedEmbedding(new float[]{1, 0}), TOKENIZER);
        KnowledgeSearchOptions options = new KnowledgeSearchOptions(
            5, 0.0, 256, 60, 100, 50);

        KnowledgeSearchResult result = searcher.search(SCOPE, "alpha", options);

        assertEquals(1, result.hits().size());
        assertEquals("parent-1", result.hits().get(0).parentChunkId());
        assertEquals(256, result.hits().get(0).context().length());
        assertEquals(256, result.contextChars());
        assertTrue(result.hits().get(0).excerpt().length() <= 300);

        KnowledgeSearchOptions roomy = new KnowledgeSearchOptions(
            5, 0.0, 1000, 60, 100, 50);
        KnowledgeSearchResult merged = searcher.search(SCOPE, "alpha", roomy);
        assertEquals(2, merged.hits().size());
        assertEquals(2, merged.hits().stream().map(KnowledgeSearchHit::parentChunkId)
            .distinct().count());
        assertTrue(merged.contextChars() <= 1000);
    }

    @Test
    void queryAwareIndexReceivesTokensAndVectorBeforeScoring() {
        KnowledgeSearchCandidate candidate = candidate(
            "chk_1", "doc_1", "alpha beta", Map.of("alpha", 2, "beta", 1),
            3, new float[]{1, 0}, "parent-1");
        QueryAwareIndex index = new QueryAwareIndex(List.of(candidate));
        KnowledgeHybridSearcher searcher = new KnowledgeHybridSearcher(
            index, new FixedEmbedding(new float[]{1, 0}), TOKENIZER);
        KnowledgeSearchOptions options = new KnowledgeSearchOptions(
            5, 0.0, 1000, 60, 321, 50);

        KnowledgeSearchResult result = searcher.search(
            SCOPE, "alpha alpha beta", options);

        assertEquals(1, result.hits().size());
        assertEquals(1, index.queryAwareCalls);
        assertEquals(0, index.legacyCalls);
        assertEquals(List.of("alpha", "beta"), index.queryTerms);
        assertEquals(2, index.queryVector.length);
        assertEquals(321, index.vectorTopK);
        assertEquals(321, index.lexicalTopK);
    }

    private static KnowledgeSearchCandidate candidate(
        String chunkId,
        String documentId,
        String content,
        Map<String, Integer> terms,
        int tokenCount,
        float[] embedding,
        String parentId
    ) {
        return candidateWithParent(chunkId, documentId, content, "Parent " + parentId,
            terms, tokenCount, embedding, parentId);
    }

    private static KnowledgeSearchCandidate candidateWithParent(
        String chunkId,
        String documentId,
        String content,
        String parentContent,
        Map<String, Integer> terms,
        int tokenCount,
        float[] embedding,
        String parentId
    ) {
        return new KnowledgeSearchCandidate(
            chunkId, parentId, "tenant-a", "workspace-1", "kb_1", documentId,
            documentId + ".md", "Heading", "line:1", content, parentContent,
            "fixed-embedding", embedding.length, embedding, tokenCount, terms,
            "sha-" + chunkId, NOW);
    }

    private static final class StubIndex implements KnowledgeSearchIndex {

        private final List<KnowledgeSearchCandidate> candidates;

        private StubIndex(List<KnowledgeSearchCandidate> candidates) {
            this.candidates = candidates;
        }

        @Override
        public List<KnowledgeSearchCandidate> findCandidates(
            KnowledgeSearchScope scope,
            String embeddingModel,
            int dimensions,
            int limit
        ) {
            return candidates;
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
            String tenantId,
            String workspaceId,
            String kbId,
            String documentId,
            String chunkId
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void updateChunkEnabled(
            String tenantId,
            String workspaceId,
            String kbId,
            String documentId,
            String chunkId,
            boolean enabled,
            Instant now
        ) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FixedEmbedding implements EmbeddingClient {

        private final float[] vector;

        private FixedEmbedding(float[] vector) {
            this.vector = vector;
        }

        @Override
        public String model() {
            return "fixed-embedding";
        }

        @Override
        public int dimensions() {
            return vector.length;
        }

        @Override
        public List<float[]> embed(List<String> texts) {
            return texts.stream().map(text -> vector.clone()).toList();
        }
    }

    private static final class QueryAwareIndex implements KnowledgeSearchIndex {

        private final List<KnowledgeSearchCandidate> candidates;
        private int queryAwareCalls;
        private int legacyCalls;
        private List<String> queryTerms = List.of();
        private float[] queryVector = new float[0];
        private int vectorTopK;
        private int lexicalTopK;

        private QueryAwareIndex(List<KnowledgeSearchCandidate> candidates) {
            this.candidates = candidates;
        }

        @Override
        public List<KnowledgeSearchCandidate> findCandidates(
            KnowledgeSearchScope scope,
            String embeddingModel,
            int dimensions,
            float[] queryVector,
            List<String> queryTerms,
            int vectorTopK,
            int lexicalTopK
        ) {
            queryAwareCalls++;
            this.queryVector = queryVector.clone();
            this.queryTerms = List.copyOf(queryTerms);
            this.vectorTopK = vectorTopK;
            this.lexicalTopK = lexicalTopK;
            return candidates;
        }

        @Override
        public List<KnowledgeSearchCandidate> findCandidates(
            KnowledgeSearchScope scope,
            String embeddingModel,
            int dimensions,
            int limit
        ) {
            legacyCalls++;
            return candidates;
        }

        @Override
        public void replaceDocumentIndex(
            String documentId, List<KnowledgeChunkIndexEntry> entries) {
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
            String documentId, String chunkId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void updateChunkEnabled(
            String tenantId, String workspaceId, String kbId,
            String documentId, String chunkId, boolean enabled, Instant now) {
            throw new UnsupportedOperationException();
        }
    }
}
