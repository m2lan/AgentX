package com.agentx.platform.core.runtime;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded, plain-text citation emitted after a controlled knowledge retrieval.
 * It contains locating metadata and a safe excerpt, never vectors, credentials
 * or unmatched chunks.
 */
public record RetrievalCitation(
    String kbId,
    String documentId,
    String documentName,
    String chunkId,
    String parentChunkId,
    String headingPath,
    String locator,
    double score,
    String excerpt
) {

    public static final int MAX_EXCERPT_CHARS = 300;

    public RetrievalCitation {
        kbId = Objects.requireNonNull(kbId, "kbId");
        documentId = Objects.requireNonNull(documentId, "documentId");
        documentName = documentName == null ? "" : documentName;
        chunkId = Objects.requireNonNull(chunkId, "chunkId");
        headingPath = headingPath == null ? "" : headingPath;
        locator = locator == null ? "" : locator;
        if (!Double.isFinite(score) || score < 0.0 || score > 1.0) {
            throw new IllegalArgumentException("citation score must be between 0 and 1");
        }
        excerpt = excerpt == null ? "" : excerpt;
        if (excerpt.length() > MAX_EXCERPT_CHARS) {
            excerpt = excerpt.substring(0, MAX_EXCERPT_CHARS);
        }
    }

    public Map<String, Object> toEventData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kbId", kbId);
        data.put("documentId", documentId);
        data.put("documentName", documentName);
        data.put("chunkId", chunkId);
        data.put("parentChunkId", parentChunkId);
        data.put("headingPath", headingPath);
        data.put("locator", locator);
        data.put("score", score);
        data.put("excerpt", excerpt);
        return data;
    }
}
