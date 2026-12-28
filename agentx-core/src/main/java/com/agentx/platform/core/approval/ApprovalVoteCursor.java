package com.agentx.platform.core.approval;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

/**
 * Opaque keyset position in approval vote order
 * {@code decidedAt ASC, approverExternalUserId ASC}. It is only a sort
 * position, never an authorization credential.
 */
public record ApprovalVoteCursor(Instant decidedAt, String approverExternalUserId) {

    private static final String VERSION = "v1";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    public ApprovalVoteCursor {
        if (decidedAt == null) {
            throw new IllegalArgumentException("decidedAt is required");
        }
        if (approverExternalUserId == null || approverExternalUserId.isEmpty()
            || approverExternalUserId.length() > 160) {
            throw new IllegalArgumentException("approverExternalUserId is invalid");
        }
    }

    public String encode() {
        String encodedApprover = ENCODER.encodeToString(
            approverExternalUserId.getBytes(StandardCharsets.UTF_8));
        String payload = VERSION + ":" + decidedAt.toEpochMilli() + ":" + encodedApprover;
        return ENCODER.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public static ApprovalVoteCursor decode(String token) {
        if (token == null || token.isEmpty()) {
            throw new IllegalArgumentException("cursor is blank");
        }
        try {
            String[] parts = new String(DECODER.decode(token), StandardCharsets.UTF_8)
                .split(":", -1);
            if (parts.length != 3 || !VERSION.equals(parts[0])) {
                throw new IllegalArgumentException("unsupported cursor version");
            }
            String approver = new String(DECODER.decode(parts[2]), StandardCharsets.UTF_8);
            return new ApprovalVoteCursor(
                Instant.ofEpochMilli(Long.parseLong(parts[1])), approver);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid approval vote cursor", exception);
        }
    }
}
