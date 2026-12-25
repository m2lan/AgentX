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

    record ClaimedCursor(String cursorToken) {
    }
}
