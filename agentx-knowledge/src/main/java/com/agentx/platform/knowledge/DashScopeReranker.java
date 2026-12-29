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
 * DashScope text-rerank client. Scores are validated and clamped to the
 * platform's normalized {@code [0, 1]} range.
 */
public final class DashScopeReranker implements Reranker {

    private static final int MAX_CANDIDATES = 256;

    private final URI endpoint;
    private final String apiKey;
    private final String model;
    private final BoundedJsonHttpClient http;
    private final ObjectMapper json = JsonMapper.builder().build();

    public DashScopeReranker(String baseUrl, String apiKey, String model) {
        this(baseUrl, apiKey, model, Duration.ofSeconds(30));
    }

    public DashScopeReranker(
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
            baseUrl, "/services/rerank/text-rerank/text-rerank",
            "DashScope rerank");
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
                "input", Map.of("query", query, "documents", candidates),
                "parameters", Map.of("top_n", candidates.size())),
            "DashScope rerank");
        JsonNode results = response.path("output").path("results");
        if (!results.isArray() || results.size() != candidates.size()) {
            throw new KnowledgeProviderException(
                "DashScope rerank response did not score every candidate");
        }
        List<IndexedScore> indexed = new ArrayList<>(candidates.size());
        for (JsonNode result : results) {
            int index = result.path("index").asInt(-1);
            JsonNode scoreNode = result.path("relevance_score");
            if (index < 0 || index >= candidates.size() || !scoreNode.isNumber()) {
                throw new KnowledgeProviderException(
                    "DashScope rerank response contained an invalid score entry");
            }
            double score = scoreNode.doubleValue();
            if (!Double.isFinite(score)) {
                throw new KnowledgeProviderException(
                    "DashScope rerank response contained a non-finite score");
            }
            indexed.add(new IndexedScore(index, Math.max(0.0, Math.min(1.0, score))));
        }
        indexed.sort(Comparator.comparingInt(IndexedScore::index));
        for (int i = 0; i < indexed.size(); i++) {
            if (indexed.get(i).index() != i) {
                throw new KnowledgeProviderException(
                    "DashScope rerank response indices were not contiguous");
            }
        }
        return indexed.stream().map(IndexedScore::score).toList();
    }

    private record IndexedScore(int index, double score) {
    }
}
