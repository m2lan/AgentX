package com.agentx.platform.core.knowledge;

/**
 * Parent/child chunking sizes. Defaults keep parents around 800–1500 chars
 * and searchable children around 200–450 chars with a small overlap.
 */
public record KnowledgeChunkConfig(
    int maxParentChars,
    int maxChildChars,
    int overlapChars
) {

    public KnowledgeChunkConfig {
        if (maxParentChars < 200 || maxParentChars > 8000) {
            throw new IllegalArgumentException(
                "maxParentChars must be between 200 and 8000");
        }
        if (maxChildChars < 50 || maxChildChars > maxParentChars) {
            throw new IllegalArgumentException(
                "maxChildChars must be between 50 and maxParentChars");
        }
        if (overlapChars < 0 || overlapChars > maxChildChars / 2) {
            throw new IllegalArgumentException(
                "overlapChars must be between 0 and half of maxChildChars");
        }
    }

    public static KnowledgeChunkConfig defaults() {
        return new KnowledgeChunkConfig(1200, 350, 40);
    }
}
