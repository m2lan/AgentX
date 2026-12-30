package com.agentx.platform.core.console;

import java.time.Instant;
import java.util.Optional;

/**
 * Server-side storage for pending OIDC authorization transactions. The
 * production implementation is shared by all console instances so a login
 * started on one replica can be completed on another with no sticky session.
 *
 * <p>Every state can be consumed at most once, even under concurrent
 * callbacks. Records whose {@code expiresAt} is not after the supplied
 * instant are treated as expired and rejected.</p>
 */
public interface OidcAuthStateStore {

    /**
     * Persists a new pending transaction and applies bounded expiry cleanup.
     * When more than {@code maxPendingStates} entries would be retained, the
     * oldest entries are evicted in bounded batches.
     */
    void save(OidcAuthState state, Instant now, int maxPendingStates);

    /**
     * Atomically consumes the state identified by its SHA-256 digest. Returns
     * the stored transaction only when it existed, was not expired and this
     * caller won the one-time consumption.
     */
    Optional<OidcAuthState> consume(String stateSha256, Instant now);

    /**
     * Consumes the state only when the browser binding digest matches the
     * stored value. Returns true only when a live matching entry was removed.
     */
    boolean cancel(String stateSha256, String browserBindingSha256, Instant now);

    /**
     * Deletes at most one bounded batch of expired entries.
     *
     * @return the number of rows removed by this call
     */
    int deleteExpired(Instant now);
}
