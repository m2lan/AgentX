package com.agentx.platform.core.audit;

import java.time.Instant;
import java.util.Optional;

/**
 * Durable single-writer cursor/lease for automatic SIEM audit delivery.
 * A claim is a short exclusive lease; only the successful owner may advance
 * the cursor. The token is an opaque audit keyset position, never authority.
 */
public interface AuditSiemCursorStore {

    /**
     * Atomically claims the single scheduler lease. Empty means another
     * worker currently holds it. A claimed cursor token may be null when no
     * page has ever been delivered.
     */
    Optional<ClaimedCursor> tryClaim(String owner, Instant now, Instant leaseUntil);

    /**
     * Advances the cursor and releases the lease when {@code owner} still
     * holds it. Returns false when the lease was lost.
     */
    boolean complete(String owner, String cursorToken, Instant now);

    /**
     * Releases the lease on an empty/failed tick without changing the cursor.
     */
    void release(String owner, Instant now);

    /**
     * Reports the durable cursor and current lease without claiming it.
     */
    default Optional<CursorStatus> status() {
        return Optional.empty();
    }

    /**
     * Clears the durable cursor only when no live scheduler lease exists.
     * Returns false when an unexpired lease prevents a safe replay reset.
     */
    default boolean reset(Instant now) {
        throw new UnsupportedOperationException("This cursor store does not support replay reset");
    }

    record ClaimedCursor(String cursorToken) {
    }

    record CursorStatus(
        String cursorToken,
        String lockedBy,
        Instant lockedUntil,
        Instant updatedAt
    ) {
    }
}
