package com.agentx.platform.core.audit;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Keyset position in the stable audit ordering
 * {@code occurredAt DESC, sequence DESC, runId DESC}.
 *
 * <p>The opaque token encodes the last row of a returned page. It is not an
 * authorization credential: the next query still derives tenant, workspace
 * and agent scope exclusively from the authenticated principal.</p>
 */
public record ToolCallAuditCursor(Instant occurredAt, long sequence, String runId) {

    private static final String VERSION = "v1";
    private static final int MAX_RUN_ID_LENGTH = 80;
    private static final Pattern RUN_ID = Pattern.compile("[A-Za-z0-9_.-]{1,80}");

    public ToolCallAuditCursor {
        if (occurredAt == null) {
            throw new IllegalArgumentException("occurredAt is required");
        }
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence must be positive");
        }
        if (runId == null || runId.length() > MAX_RUN_ID_LENGTH
            || !RUN_ID.matcher(runId).matches()) {
            throw new IllegalArgumentException("runId is invalid");
        }
    }

    public String encode() {
        String payload = VERSION + ":" + occurredAt.toEpochMilli() + ":" + sequence + ":" + runId;
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public static ToolCallAuditCursor decode(String token) {
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("cursor is blank");
        }
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(token);
            String[] parts = new String(bytes, StandardCharsets.UTF_8).split(":", -1);
            if (parts.length != 4 || !VERSION.equals(parts[0])) {
                throw new IllegalArgumentException("unsupported cursor version");
            }
            long occurredAtMillis = Long.parseLong(parts[1]);
            long sequence = Long.parseLong(parts[2]);
            return new ToolCallAuditCursor(
                Instant.ofEpochMilli(occurredAtMillis), sequence, parts[3]);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid audit cursor", exception);
        }
    }
}
