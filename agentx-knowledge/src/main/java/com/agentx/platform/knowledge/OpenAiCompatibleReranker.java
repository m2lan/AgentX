package com.agentx.platform.knowledge;

import com.agentx.platform.core.model.Reranker;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Cohere-style JSON rerank client for OpenAI-compatible gateways. The response
 * must assign one normalized score to every candidate; missing entries fail
 * closed instead of silently shrinking the candidate set.
 */
public final class OpenAiCompatibleReranker implements Reranker {

    private static final int MAX_CANDIDATES = 256;

    private final URI endpoint;
    private final String apiKey;
    private final String model;
    private final BoundedJsonHttpClient http;
    private final ObjectMapper json = JsonMapper.builder().build();

    public OpenAiCompatibleReranker(
        String baseUrl,
        String apiKey,
        String model
    ) {
        this(baseUrl, apiKey, model, Duration.ofSeconds(30));
    }

    public OpenAiCompatibleReranker(
        String baseUrl,
        String apiKey,
        String model,
        Duration timeout
    ) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("Rerank API key is required");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("Rerank model is required");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("Rerank timeout must be positive");
        }
        this.endpoint = BoundedJsonHttpClient.endpoint(
            baseUrl, "/rerank", "Rerank");
        this.apiKey = apiKey;
        this.model = model.strip();
        this.http = new BoundedJsonHttpClient(
            json, timeout, BoundedJsonHttpClient.MAX_RESPONSE_BYTES);
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public List<Double> rerank(String query, List<String> candidates) {
        if (query == null || candidates == null) {
            throw new IllegalArgumentException("query and candidates are required");
        }
        if (candidates.isEmpty()) {
            return List.of();
        }
        if (candidates.size() > MAX_CANDIDATES) {
            throw new IllegalArgumentException("Too many rerank candidates");
        }
        JsonNode response = http.post(
            endpoint,
            apiKey,
            Map.of(
                "model", model,
                "query", query,
                "documents", candidates,
                "top_n", candidates.size(),
                "return_documents", false),
            "Rerank");
        return scores(response.path("results"), candidates.size(), "relevance_score");
    }

    private static List<Double> scores(
        JsonNode results,
        int expected,
        String scoreField
    ) {
        if (!results.isArray() || results.size() != expected) {
            throw new KnowledgeProviderException(
                "Rerank response did not score every candidate");
        }
        List<IndexedScore> indexed = new ArrayList<>(expected);
        for (JsonNode result : results) {
            int index = result.path("index").asInt(-1);
            JsonNode scoreNode = result.path(scoreField);
            if (index < 0 || index >= expected || !scoreNode.isNumber()) {
                throw new KnowledgeProviderException(
                    "Rerank response contained an invalid score entry");
            }
            double score = scoreNode.doubleValue();
            if (!Double.isFinite(score)) {
                throw new KnowledgeProviderException(
                    "Rerank response contained a non-finite score");
            }
            indexed.add(new IndexedScore(index, Math.max(0.0, Math.min(1.0, score))));
        }
        indexed.sort(Comparator.comparingInt(IndexedScore::index));
        for (int i = 0; i < indexed.size(); i++) {
            if (indexed.get(i).index() != i) {
                throw new KnowledgeProviderException(
                    "Rerank response indices were not contiguous");
            }
        }
        return indexed.stream().map(IndexedScore::score).toList();
    }

    private record IndexedScore(int index, double score) {
    }
}
