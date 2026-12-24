package com.agentx.platform.core.approval;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Keyset position in the approver queue ordering
 * {@code createdAt ASC, approvalId ASC}.
 *
 * <p>The opaque value is only a sort position, never an authorization
 * credential: every query still filters by the authenticated token scope,
 * the {@code approver} role, PENDING/RUNNING state and exclusion of the
 * approver's own runs.</p>
 */
public record PendingApprovalCursor(Instant createdAt, String approvalId) {

    private static final String VERSION = "v1";
    private static final Pattern APPROVAL_ID = Pattern.compile("[A-Za-z0-9_.-]{1,80}");

    public PendingApprovalCursor {
        if (createdAt == null) {
            throw new IllegalArgumentException("createdAt is required");
        }
        if (approvalId == null || !APPROVAL_ID.matcher(approvalId).matches()) {
            throw new IllegalArgumentException("approvalId is invalid");
        }
    }

    public String encode() {
        String payload = VERSION + ":" + createdAt.toEpochMilli() + ":" + approvalId;
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public static PendingApprovalCursor decode(String token) {
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("cursor is blank");
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8)
                .split(":", -1);
            if (parts.length != 3 || !VERSION.equals(parts[0])) {
                throw new IllegalArgumentException("unsupported cursor version");
            }
            return new PendingApprovalCursor(
                Instant.ofEpochMilli(Long.parseLong(parts[1])), parts[2]);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid approval cursor", exception);
        }
    }
}
