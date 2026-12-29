package com.agentx.platform.knowledge.parse;

/**
 * Conservative parse limits. They are configurable by the server but always
 * enforced before text is handed to chunking or embedding.
 */
public record KnowledgeParseLimits(
    int maxFileBytes,
    int maxPages,
    int maxLines,
    int maxChunks,
    int maxZipRatioPercent,
    long maxZipUncompressedBytes,
    int maxTextChars
) {

    public static final int DEFAULT_MAX_FILE_BYTES = 10 * 1024 * 1024;
    public static final int DEFAULT_MAX_PAGES = 500;
    public static final int DEFAULT_MAX_LINES = 100_000;
    public static final int DEFAULT_MAX_CHUNKS = 2_000;
    public static final int DEFAULT_MAX_ZIP_RATIO_PERCENT = 100;
    public static final long DEFAULT_MAX_ZIP_UNCOMPRESSED_BYTES = 100L * 1024 * 1024;
    public static final int DEFAULT_MAX_TEXT_CHARS = 5_000_000;

    public KnowledgeParseLimits {
        if (maxFileBytes < 1 || maxPages < 1 || maxLines < 1 || maxChunks < 1
            || maxZipRatioPercent < 1 || maxZipUncompressedBytes < 1
            || maxTextChars < 1) {
            throw new IllegalArgumentException("all parse limits must be positive");
        }
    }

    public static KnowledgeParseLimits defaults() {
        return new KnowledgeParseLimits(
            DEFAULT_MAX_FILE_BYTES,
            DEFAULT_MAX_PAGES,
            DEFAULT_MAX_LINES,
            DEFAULT_MAX_CHUNKS,
            DEFAULT_MAX_ZIP_RATIO_PERCENT,
            DEFAULT_MAX_ZIP_UNCOMPRESSED_BYTES,
            DEFAULT_MAX_TEXT_CHARS);
    }
}
