package com.agentx.platform.core.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Deterministic lexical/vector reranker for offline acceptance. Scores are
 * non-negative cosine similarities in {@code [0, 1]} and never widen or drop
 * the candidate list.
 */
public final class ContractReranker implements Reranker {

    public static final String MODEL = "contract-rerank";

    private final EmbeddingClient embeddings;

    public ContractReranker(EmbeddingClient embeddings) {
        this.embeddings = Objects.requireNonNull(embeddings, "embeddings");
    }

    @Override
    public String model() {
        return MODEL;
    }

    @Override
    public List<Double> rerank(String query, List<String> candidates) {
        if (query == null || candidates == null) {
            throw new IllegalArgumentException("query and candidates are required");
        }
        float[] queryVector = embeddings.embed(query);
        List<float[]> vectors = embeddings.embed(new ArrayList<>(candidates));
        List<Double> scores = new ArrayList<>(candidates.size());
        for (float[] vector : vectors) {
            double score = ContractEmbeddingClient.cosine(queryVector, vector);
            scores.add(Math.max(0.0, Math.min(1.0, score)));
        }
        return scores;
    }
}
