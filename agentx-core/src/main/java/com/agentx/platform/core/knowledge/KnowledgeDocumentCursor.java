package com.agentx.platform.core.knowledge;

import java.time.Instant;

/**
 * Opaque keyset position for document listings, ordered by
 * (createdAt DESC, documentId DESC).
 */
public record KnowledgeDocumentCursor(Instant createdAt, String documentId) {

    public static String encode(KnowledgeDocument document) {
        return encode(document.createdAt(), document.documentId());
    }

    public static String encode(Instant createdAt, String documentId) {
        return KnowledgeBaseCursor.encode(createdAt, documentId);
    }

    public static KnowledgeDocumentCursor decode(String token) {
        String[] parts = KnowledgeBaseCursor.decodeParts(token, 80);
        try {
            return new KnowledgeDocumentCursor(
                Instant.ofEpochMilli(Long.parseLong(parts[0])), parts[1]);
        } catch (RuntimeException malformed) {
            throw KnowledgeBaseCursor.invalid();
        }
    }
}
