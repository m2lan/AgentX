package com.agentx.platform.core.agent;

import com.agentx.platform.core.error.PlatformException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

/**
 * Opaque keyset position for the scoped agent list, ordered by
 * (updatedAt DESC, agentId DESC). It is a position, not an authorization token.
 */
public record AgentCursor(Instant updatedAt, String agentId) {

    public static String encode(AgentRecord record) {
        String raw = record.draft().updatedAt().toEpochMilli() + "\n" + record.agentId();
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static AgentCursor decode(String token) {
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
            String agentId = raw.substring(newline + 1);
            if (agentId.isBlank() || agentId.length() > 128) {
                throw invalid();
            }
            return new AgentCursor(updatedAt, agentId);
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
