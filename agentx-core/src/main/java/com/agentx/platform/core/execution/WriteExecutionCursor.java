package com.agentx.platform.core.execution;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Keyset position for the newest-first execution ledger ordering
 * {@code createdAt DESC, executionId DESC}. The cursor is only a sort position:
 * every query still filters by the authenticated tenant/workspace/agent scope.
 */
public record WriteExecutionCursor(Instant createdAt, String executionId) {

    private static final String VERSION = "v1";
    private static final Pattern EXECUTION_ID = Pattern.compile("[A-Za-z0-9_.-]{1,80}");

    public WriteExecutionCursor {
        if (createdAt == null) {
            throw new IllegalArgumentException("createdAt is required");
        }
        if (executionId == null || !EXECUTION_ID.matcher(executionId).matches()) {
            throw new IllegalArgumentException("executionId is invalid");
        }
    }

    public String encode() {
        String payload = VERSION + ":" + createdAt.toEpochMilli() + ":" + executionId;
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public static WriteExecutionCursor decode(String token) {
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("cursor is blank");
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8)
                .split(":", -1);
            if (parts.length != 3 || !VERSION.equals(parts[0])) {
                throw new IllegalArgumentException("unsupported cursor version");
            }
            return new WriteExecutionCursor(
                Instant.ofEpochMilli(Long.parseLong(parts[1])), parts[2]);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid execution cursor", exception);
        }
    }
}
