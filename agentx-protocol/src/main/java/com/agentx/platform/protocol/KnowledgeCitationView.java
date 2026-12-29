package com.agentx.platform.protocol;

/**
 * Bounded, plain-text citation exposed to clients. It contains locating
 * metadata and a safe excerpt, never vectors, credentials or hidden chunks.
 */
public record KnowledgeCitationView(
    String documentId,
    String documentName,
    String chunkId,
    String parentChunkId,
    String headingPath,
    String locator,
    String excerpt
) {
}
