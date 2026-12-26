package com.agentx.platform.core.session;

import com.agentx.platform.core.error.PlatformException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

/**
 * Opaque keyset position for the session list, ordered by
 * (updatedAt DESC, sessionId DESC). It is not an authorization credential.
 */
public record SessionCursor(Instant updatedAt, String sessionId) {

    public static String encode(AgentSession session) {
        String raw = session.updatedAt().toEpochMilli() + "\n" + session.sessionId();
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static SessionCursor decode(String token) {
        if (token == null || token.isBlank() || token.length() > 512) {
            throw invalid();
        }
        try {
            String raw = new String(
                Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            int newline = raw.indexOf('\n');
            if (newline <= 0 || newline != raw.lastIndexOf('\n')) {
                throw invalid();
            }
            Instant updatedAt = Instant.ofEpochMilli(Long.parseLong(raw.substring(0, newline)));
            String sessionId = raw.substring(newline + 1);
            if (sessionId.isBlank() || sessionId.length() > 160) {
                throw invalid();
            }
            return new SessionCursor(updatedAt, sessionId);
        } catch (PlatformException invalid) {
            throw invalid;
        } catch (RuntimeException malformed) {
            throw invalid();
        }
    }

    private static PlatformException invalid() {
        return PlatformException.invalid("cursor is invalid");
    }
}
