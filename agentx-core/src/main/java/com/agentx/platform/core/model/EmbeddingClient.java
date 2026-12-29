package com.agentx.platform.core.model;

import java.util.List;

/**
 * Server-side text embedding port used by knowledge ingestion and retrieval.
 * Implementations must never expose credentials or upstream error bodies.
 */
public interface EmbeddingClient {

    /**
     * Provider model identifier recorded with the knowledge index.
     */
    String model();

    /**
     * Expected vector width. Implementations fail closed when a provider
     * response has a different dimension.
     */
    int dimensions();

    /**
     * Embeds a bounded batch in input order. The returned list has exactly the
     * same size as {@code texts}, and every vector has {@link #dimensions()}
     * entries.
     */
    List<float[]> embed(List<String> texts);

    default float[] embed(String text) {
        if (text == null) {
            throw new IllegalArgumentException("text is required");
        }
        return embed(List.of(text)).get(0);
    }
}
