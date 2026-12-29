package com.agentx.platform.knowledge;

import com.agentx.platform.core.model.EmbeddingClient;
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
 * DashScope text-embedding client. It shares the same bounded transport and
 * vector validation rules as the OpenAI-compatible adapter.
 */
public final class DashScopeEmbeddingClient implements EmbeddingClient {

    private static final int MAX_TEXTS_PER_REQUEST = 10;
    private static final int MAX_TEXT_CHARS = 32_768;

    private final URI endpoint;
    private final String apiKey;
    private final String model;
    private final int dimensions;
    private final BoundedJsonHttpClient http;
    private final ObjectMapper json = JsonMapper.builder().build();

    public DashScopeEmbeddingClient(
        String baseUrl,
        String apiKey,
        String model,
        int dimensions
    ) {
        this(baseUrl, apiKey, model, dimensions, Duration.ofSeconds(30));
    }

    public DashScopeEmbeddingClient(
        String baseUrl,
        String apiKey,
        String model,
        int dimensions,
        Duration timeout
    ) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("Embedding API key is required");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("Embedding model is required");
        }
        if (dimensions < 8 || dimensions > 4096) {
            throw new IllegalArgumentException("Embedding dimensions must be between 8 and 4096");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("Embedding timeout must be positive");
        }
        this.endpoint = BoundedJsonHttpClient.endpoint(
            baseUrl, "/services/embeddings/text-embedding/text-embedding",
            "DashScope embedding");
        this.apiKey = apiKey;
        this.model = model.strip();
        this.dimensions = dimensions;
        this.http = new BoundedJsonHttpClient(
            json, timeout, BoundedJsonHttpClient.MAX_RESPONSE_BYTES);
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        if (texts == null) {
            throw new IllegalArgumentException("texts are required");
        }
        if (texts.isEmpty()) {
            return List.of();
        }
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += MAX_TEXTS_PER_REQUEST) {
            List<String> batch = texts.subList(
                start, Math.min(texts.size(), start + MAX_TEXTS_PER_REQUEST));
            for (String text : batch) {
                if (text == null) {
                    throw new IllegalArgumentException("Embedding text is required");
                }
                if (text.length() > MAX_TEXT_CHARS) {
                    throw new IllegalArgumentException("Embedding text exceeds the size limit");
                }
            }
            vectors.addAll(embedBatch(batch));
        }
        return vectors;
    }

    private List<float[]> embedBatch(List<String> batch) {
        JsonNode response = http.post(
            endpoint,
            apiKey,
            Map.of(
                "model", model,
                "input", Map.of("texts", batch),
                "parameters", Map.of("dimension", dimensions)),
            "DashScope embedding");
        JsonNode embeddings = response.path("output").path("embeddings");
        if (!embeddings.isArray() || embeddings.size() != batch.size()) {
            throw new KnowledgeProviderException(
                "DashScope embedding response did not contain one vector per input");
        }
        List<IndexedVector> indexed = new ArrayList<>(batch.size());
        for (JsonNode item : embeddings) {
            int index = item.path("text_index").asInt(-1);
            JsonNode embedding = item.path("embedding");
            if (index < 0 || index >= batch.size() || !embedding.isArray()) {
                throw new KnowledgeProviderException(
                    "DashScope embedding response contained an invalid vector entry");
            }
            indexed.add(new IndexedVector(index, vector(embedding)));
        }
        indexed.sort(Comparator.comparingInt(IndexedVector::index));
        for (int i = 0; i < indexed.size(); i++) {
            if (indexed.get(i).index() != i) {
                throw new KnowledgeProviderException(
                    "DashScope embedding response indices were not contiguous");
            }
        }
        return indexed.stream().map(IndexedVector::vector).toList();
    }

    private float[] vector(JsonNode embedding) {
        if (embedding.size() != dimensions) {
            throw new KnowledgeProviderException(
                "Embedding vector dimension did not match the configured dimension");
        }
        float[] vector = new float[dimensions];
        for (int i = 0; i < dimensions; i++) {
            JsonNode value = embedding.get(i);
            if (!value.isNumber()) {
                throw new KnowledgeProviderException(
                    "DashScope embedding response contained a non-numeric value");
            }
            float number = value.floatValue();
            if (!Float.isFinite(number)) {
                throw new KnowledgeProviderException(
                    "DashScope embedding response contained a non-finite value");
            }
            vector[i] = number;
        }
        return vector;
    }

    private record IndexedVector(int index, float[] vector) {
    }
}
