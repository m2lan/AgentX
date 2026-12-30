package com.agentx.platform.knowledge.search;

import com.agentx.platform.core.knowledge.search.KnowledgeSearchCandidate;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchHit;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchOptions;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchResult;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import com.agentx.platform.core.model.EmbeddingClient;
import com.agentx.platform.core.model.Reranker;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * BM25 + dense-vector hybrid retrieval with RRF fusion, optional reranking,
 * parent-context deduplication and a hard context-character budget.
 *
 * <p>The index port returns only candidates already filtered by every security
 * predicate. This class never re-checks or widens authorization, and no
 * unauthorized row can enter BM25, vector scoring, RRF or the returned context.</p>
 */
public final class KnowledgeHybridSearcher {

    private static final int MAX_EXCERPT_CHARS = 300;
    private static final double BM25_K1 = 1.2;
    private static final double BM25_B = 0.75;

    private final KnowledgeSearchIndex index;
    private final EmbeddingClient embeddings;
    private final KnowledgeTokenizer tokenizer;
    private final Reranker reranker;

    public KnowledgeHybridSearcher(
        KnowledgeSearchIndex index,
        EmbeddingClient embeddings,
        KnowledgeTokenizer tokenizer
    ) {
        this(index, embeddings, tokenizer, null);
    }

    public KnowledgeHybridSearcher(
        KnowledgeSearchIndex index,
        EmbeddingClient embeddings,
        KnowledgeTokenizer tokenizer,
        Reranker reranker
    ) {
        this.index = Objects.requireNonNull(index, "index");
        this.embeddings = Objects.requireNonNull(embeddings, "embeddings");
        this.tokenizer = Objects.requireNonNull(tokenizer, "tokenizer");
        this.reranker = reranker;
    }

    public KnowledgeSearchResult search(
        KnowledgeSearchScope scope,
        String query,
        KnowledgeSearchOptions options
    ) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(options, "options");
        if (query == null || query.isBlank()) {
            return new KnowledgeSearchResult(List.of(), 0);
        }
        List<String> queryTokens = tokenizer.tokens(query);
        List<String> queryTermList = queryTokens.stream().distinct().toList();
        Map<String, Integer> queryTerms = tokenizer.termCounts(query);
        float[] queryVector = normalized(embeddings.embed(query));
        List<KnowledgeSearchCandidate> candidates = index.findCandidates(
            scope, embeddings.model(), embeddings.dimensions(),
            queryVector, queryTermList,
            options.maxCandidates(), options.maxCandidates());
        if (candidates.isEmpty()) {
            return new KnowledgeSearchResult(List.of(), 0);
        }
        Map<String, Integer> documentFrequency = new HashMap<>();
        int totalLength = 0;
        for (KnowledgeSearchCandidate candidate : candidates) {
            totalLength += Math.max(1, candidate.tokenCount());
            for (String term : candidate.termCounts().keySet()) {
                documentFrequency.merge(term, 1, Integer::sum);
            }
        }
        double averageLength = (double) Math.max(1, totalLength) / candidates.size();

        List<ScoredCandidate> scored = new ArrayList<>(candidates.size());
        for (KnowledgeSearchCandidate candidate : candidates) {
            double bm25 = 0;
            for (Map.Entry<String, Integer> queryTerm : queryTerms.entrySet()) {
                int tf = candidate.termCounts().getOrDefault(queryTerm.getKey(), 0);
                if (tf == 0) {
                    continue;
                }
                int df = documentFrequency.getOrDefault(queryTerm.getKey(), 0);
                double idf = Math.log(1.0
                    + (candidates.size() - df + 0.5) / (df + 0.5));
                double denominator = tf + BM25_K1 * (1.0 - BM25_B
                    + BM25_B * (Math.max(1, candidate.tokenCount()) / averageLength));
                bm25 += queryTerm.getValue() * idf * (tf * (BM25_K1 + 1.0)) / denominator;
            }
            double vector = Math.max(0.0, Math.min(1.0,
                cosine(queryVector, candidate.embedding())));
            scored.add(new ScoredCandidate(candidate, bm25, vector));
        }
        double maxBm25 = scored.stream()
            .mapToDouble(ScoredCandidate::bm25Raw).max().orElse(0);
        for (ScoredCandidate candidate : scored) {
            candidate.bm25 = maxBm25 == 0 ? 0 : candidate.bm25Raw / maxBm25;
            if (candidate.bm25 > 0) {
                candidate.bm25 = Math.max(0.0, Math.min(1.0, candidate.bm25));
            }
        }

        List<ScoredCandidate> byBm25 = scored.stream()
            .filter(candidate -> candidate.bm25Raw > 0)
            .sorted(Comparator.comparingDouble(ScoredCandidate::bm25Raw).reversed()
                .thenComparing(candidate -> candidate.source.chunkId()))
            .toList();
        List<ScoredCandidate> byVector = scored.stream()
            .filter(candidate -> candidate.vector > 0)
            .sorted(Comparator.comparingDouble(ScoredCandidate::vector).reversed()
                .thenComparing(candidate -> candidate.source.chunkId()))
            .toList();
        Map<String, ScoredCandidate> union = new LinkedHashMap<>();
        for (ScoredCandidate candidate : byBm25) {
            union.put(candidate.source.chunkId(), candidate);
        }
        for (ScoredCandidate candidate : byVector) {
            union.put(candidate.source.chunkId(), candidate);
        }
        if (union.isEmpty()) {
            return new KnowledgeSearchResult(List.of(), 0);
        }
        addRrf(byBm25, options.rrfK());
        addRrf(byVector, options.rrfK());
        double maxRrf = union.values().stream()
            .mapToDouble(candidate -> candidate.rrf).max().orElse(0);
        for (ScoredCandidate candidate : union.values()) {
            candidate.rrf = maxRrf == 0 ? 0 : candidate.rrf / maxRrf;
        }
        List<ScoredCandidate> fused = union.values().stream()
            .sorted(Comparator.comparingDouble((ScoredCandidate candidate) -> candidate.rrf)
                .reversed().thenComparing(candidate -> candidate.source.chunkId()))
            .toList();

        List<ScoredCandidate> finalCandidates = fused;
        if (reranker != null) {
            List<ScoredCandidate> rerankPool = fused.stream()
                .limit(options.maxRerankCandidates()).toList();
            List<String> texts = rerankPool.stream()
                .map(candidate -> candidate.source.content()).toList();
            List<Double> scores = reranker.rerank(query, texts);
            if (scores == null || scores.size() != rerankPool.size()) {
                throw new IllegalStateException(
                    "Reranker did not return one score per candidate");
            }
            for (int i = 0; i < rerankPool.size(); i++) {
                double score = scores.get(i);
                if (!Double.isFinite(score) || score < 0 || score > 1) {
                    throw new IllegalStateException("Reranker returned an invalid score");
                }
                rerankPool.get(i).rerank = score;
            }
            finalCandidates = rerankPool.stream()
                .sorted(Comparator.comparingDouble(
                        (ScoredCandidate candidate) -> candidate.finalScore()).reversed()
                    .thenComparing(candidate -> candidate.source.chunkId()))
                .toList();
        }

        Map<String, ScoredCandidate> groups = new LinkedHashMap<>();
        for (ScoredCandidate candidate : finalCandidates) {
            if (candidate.finalScore() < options.minScore()) {
                continue;
            }
            String parentKey = candidate.source.parentChunkId() == null
                ? candidate.source.chunkId() : candidate.source.parentChunkId();
            ScoredCandidate existing = groups.get(parentKey);
            if (existing == null || candidate.finalScore() > existing.finalScore()
                || (candidate.finalScore() == existing.finalScore()
                    && candidate.source.chunkId().compareTo(existing.source.chunkId()) < 0)) {
                groups.put(parentKey, candidate);
            }
        }
        List<KnowledgeSearchHit> hits = new ArrayList<>();
        int usedChars = 0;
        for (ScoredCandidate candidate : groups.values()) {
            if (hits.size() >= options.topK()) {
                break;
            }
            int remaining = options.maxContextChars() - usedChars;
            if (remaining <= 0) {
                break;
            }
            String context = clean(candidate.source.parentContent().isBlank()
                ? candidate.source.content() : candidate.source.parentContent());
            if (context.isEmpty()) {
                context = clean(candidate.source.content());
            }
            if (context.isEmpty()) {
                continue;
            }
            String bounded = truncate(context, remaining);
            if (bounded.isEmpty()) {
                continue;
            }
            hits.add(new KnowledgeSearchHit(
                candidate.source.kbId(),
                candidate.source.documentId(),
                candidate.source.documentName(),
                candidate.source.chunkId(),
                candidate.source.parentChunkId(),
                candidate.source.headingPath(),
                candidate.source.locator(),
                candidate.bm25,
                candidate.vector,
                candidate.rrf,
                candidate.rerank,
                truncate(clean(candidate.source.content()), MAX_EXCERPT_CHARS),
                bounded));
            usedChars += bounded.length();
        }
        return new KnowledgeSearchResult(hits, usedChars);
    }

    private static void addRrf(List<ScoredCandidate> ranked, int rrfK) {
        for (int i = 0; i < ranked.size(); i++) {
            ranked.get(i).rrf += 1.0 / (rrfK + i + 1.0);
        }
    }

    private static float[] normalized(float[] vector) {
        if (vector == null || vector.length == 0) {
            return new float[0];
        }
        double norm = 0;
        for (float value : vector) {
            norm += value * value;
        }
        if (norm == 0) {
            return vector.clone();
        }
        float[] clone = vector.clone();
        float inverse = (float) (1.0 / Math.sqrt(norm));
        for (int i = 0; i < clone.length; i++) {
            clone[i] *= inverse;
        }
        return clone;
    }

    private static double cosine(float[] left, float[] right) {
        if (left == null || right == null || left.length == 0
            || left.length != right.length) {
            return 0;
        }
        double dot = 0;
        double leftNorm = 0;
        double rightNorm = 0;
        for (int i = 0; i < left.length; i++) {
            dot += left[i] * right[i];
            leftNorm += left[i] * left[i];
            rightNorm += right[i] * right[i];
        }
        if (leftNorm == 0 || rightNorm == 0) {
            return 0;
        }
        return dot / (Math.sqrt(leftNorm) * Math.sqrt(rightNorm));
    }

    private static String clean(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder cleaned = new StringBuilder(text.length());
        boolean lastWhitespace = false;
        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (codePoint < 0x20 || codePoint == 0x7f) {
                if (!lastWhitespace) {
                    cleaned.append(' ');
                    lastWhitespace = true;
                }
            } else {
                cleaned.appendCodePoint(codePoint);
                lastWhitespace = Character.isWhitespace(codePoint);
            }
        }
        return cleaned.toString().strip();
    }

    private static String truncate(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        int end = maxChars;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, Math.max(0, end));
    }

    private static final class ScoredCandidate {

        private final KnowledgeSearchCandidate source;
        private double bm25Raw;
        private double bm25;
        private final double vector;
        private double rrf;
        private Double rerank;

        private ScoredCandidate(
            KnowledgeSearchCandidate source,
            double bm25Raw,
            double vector
        ) {
            this.source = source;
            this.bm25Raw = bm25Raw;
            this.vector = vector;
        }

        private double bm25Raw() {
            return bm25Raw;
        }

        private double vector() {
            return vector;
        }

        private double finalScore() {
            return rerank == null ? rrf : rerank;
        }
    }
}
