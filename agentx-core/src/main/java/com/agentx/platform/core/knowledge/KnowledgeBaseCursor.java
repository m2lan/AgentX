package com.agentx.platform.core.knowledge;

import com.agentx.platform.core.error.PlatformException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

/**
 * Opaque keyset position for the scoped knowledge-base list, ordered by
 * (updatedAt DESC, kbId DESC).
 */
public record KnowledgeBaseCursor(Instant updatedAt, String kbId) {

    public static String encode(KnowledgeBase base) {
        return encode(base.updatedAt(), base.kbId());
    }

    public static String encode(Instant updatedAt, String kbId) {
        String raw = updatedAt.toEpochMilli() + "\n" + kbId;
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static KnowledgeBaseCursor decode(String token) {
        String[] parts = decodeParts(token, 80);
        try {
            return new KnowledgeBaseCursor(
                Instant.ofEpochMilli(Long.parseLong(parts[0])), parts[1]);
        } catch (RuntimeException malformed) {
            throw invalid();
        }
    }

    static String[] decodeParts(String token, int maxIdLength) {
        if (token == null || token.isBlank() || token.length() > 512) {
            throw invalid();
        }
        try {
            String raw = new String(
                Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            String[] parts = raw.split("\\n", -1);
            if (parts.length != 2 || parts[0].isEmpty()
                || parts[1].isBlank() || parts[1].length() > maxIdLength
                || parts[0].length() > 20) {
                throw invalid();
            }
            Long.parseLong(parts[0]);
            return parts;
        } catch (PlatformException invalid) {
            throw invalid;
        } catch (RuntimeException malformed) {
            throw invalid();
        }
    }

    static PlatformException invalid() {
        return PlatformException.invalid("cursor is invalid");
    }
}
