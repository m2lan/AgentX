package com.agentx.platform.core.approval;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PendingApprovalCursorTest {

    private static final Instant CREATED = Instant.parse("2026-12-24T08:00:00Z");

    @Test
    void roundTripsTimeAndApprovalId() {
        PendingApprovalCursor cursor =
            new PendingApprovalCursor(CREATED, "apr_a1.b2-c3");

        assertEquals(cursor, PendingApprovalCursor.decode(cursor.encode()));
    }

    @Test
    void rejectsMalformedCursorsAndApprovalIds() {
        assertThrows(IllegalArgumentException.class, () -> PendingApprovalCursor.decode("%%%"));
        assertThrows(IllegalArgumentException.class, () -> PendingApprovalCursor.decode(""));
        assertThrows(IllegalArgumentException.class, () -> PendingApprovalCursor.decode("bm90LWEtY3Vyc29y"));
        String wrongVersion = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("v2:1000:apr_1".getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> PendingApprovalCursor.decode(wrongVersion));
        assertThrows(IllegalArgumentException.class,
            () -> new PendingApprovalCursor(null, "apr_1"));
        assertThrows(IllegalArgumentException.class,
            () -> new PendingApprovalCursor(CREATED, " "));
        assertThrows(IllegalArgumentException.class,
            () -> new PendingApprovalCursor(CREATED, "a".repeat(81)));
    }
}
