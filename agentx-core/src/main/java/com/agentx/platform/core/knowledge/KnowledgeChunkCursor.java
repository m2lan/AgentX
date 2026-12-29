package com.agentx.platform.core.knowledge;

import com.agentx.platform.core.error.PlatformException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Opaque keyset position for chunk listings, ordered by
 * (chunkIndex ASC, chunkId ASC).
 */
public record KnowledgeChunkCursor(int chunkIndex, String chunkId) {

    public static String encode(KnowledgeChunk chunk) {
        String raw = chunk.chunkIndex() + "\n" + chunk.chunkId();
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static KnowledgeChunkCursor decode(String token) {
        String[] parts = KnowledgeBaseCursor.decodeParts(token, 80);
        try {
            int index = Integer.parseInt(parts[0]);
            if (index < 0) {
                throw KnowledgeBaseCursor.invalid();
            }
            return new KnowledgeChunkCursor(index, parts[1]);
        } catch (PlatformException invalid) {
            throw invalid;
        } catch (RuntimeException malformed) {
            throw KnowledgeBaseCursor.invalid();
        }
    }
}
