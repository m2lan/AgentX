package com.agentx.platform.core.approval;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ApprovalVoteCursorTest {

    private static final Instant DECIDED = Instant.parse("2026-12-24T08:00:00Z");

    @Test
    void roundTripsTimeAndApproverIdIncludingColons() {
        ApprovalVoteCursor cursor = new ApprovalVoteCursor(
            DECIDED, "voter:with:colons-ä");

        assertEquals(cursor, ApprovalVoteCursor.decode(cursor.encode()));
    }

    @Test
    void rejectsMalformedCursorsAndApproverIds() {
        assertThrows(IllegalArgumentException.class,
            () -> ApprovalVoteCursor.decode("%%%"));
        assertThrows(IllegalArgumentException.class,
            () -> ApprovalVoteCursor.decode(""));
        String wrongVersion = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("v2:1000:dq".getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class,
            () -> ApprovalVoteCursor.decode(wrongVersion));
        String wrongParts = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("v1:1000".getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class,
            () -> ApprovalVoteCursor.decode(wrongParts));
        assertThrows(IllegalArgumentException.class,
            () -> new ApprovalVoteCursor(null, "voter-a"));
        assertThrows(IllegalArgumentException.class,
            () -> new ApprovalVoteCursor(DECIDED, ""));
        assertThrows(IllegalArgumentException.class,
            () -> new ApprovalVoteCursor(DECIDED, "a".repeat(161)));
    }
}
