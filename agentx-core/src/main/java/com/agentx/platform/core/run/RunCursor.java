package com.agentx.platform.core.run;

import com.agentx.platform.core.error.PlatformException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

/**
 * Opaque keyset position for session run listings, ordered by
 * (createdAt DESC, runId DESC). It is not an authorization credential.
 */
public record RunCursor(Instant createdAt, String runId) {

    public static String encode(AgentRun run) {
        String raw = run.createdAt().toEpochMilli() + "\n" + run.runId();
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static RunCursor decode(String token) {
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
            Instant createdAt = Instant.ofEpochMilli(Long.parseLong(raw.substring(0, newline)));
            String runId = raw.substring(newline + 1);
            if (runId.isBlank() || runId.length() > 160) {
                throw invalid();
            }
            return new RunCursor(createdAt, runId);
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
