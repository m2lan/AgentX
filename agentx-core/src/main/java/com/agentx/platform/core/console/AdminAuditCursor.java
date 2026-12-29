package com.agentx.platform.core.console;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Keyset position for admin-audit ordering
 * {@code occurredAt DESC, auditId DESC}.
 */
public record AdminAuditCursor(Instant occurredAt, String auditId) {

    private static final String VERSION = "v1";
    private static final Pattern AUDIT_ID = Pattern.compile("[A-Za-z0-9_.-]{1,80}");

    public AdminAuditCursor {
        if (occurredAt == null) {
            throw new IllegalArgumentException("occurredAt is required");
        }
        if (auditId == null || !AUDIT_ID.matcher(auditId).matches()) {
            throw new IllegalArgumentException("auditId is invalid");
        }
    }

    public String encode() {
        String payload = VERSION + ":" + occurredAt.toEpochMilli() + ":" + auditId;
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public static AdminAuditCursor decode(String token) {
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("cursor is blank");
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8)
                .split(":", -1);
            if (parts.length != 3 || !VERSION.equals(parts[0])) {
                throw new IllegalArgumentException("unsupported cursor version");
            }
            return new AdminAuditCursor(
                Instant.ofEpochMilli(Long.parseLong(parts[1])), parts[2]);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid admin audit cursor", exception);
        }
    }
}
