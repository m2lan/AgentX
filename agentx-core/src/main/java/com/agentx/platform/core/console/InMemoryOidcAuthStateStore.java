package com.agentx.platform.core.console;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded, thread-safe in-memory store for pure unit tests and non-production
 * fallback wiring. Production uses the JDBC-backed shared store.
 */
public final class InMemoryOidcAuthStateStore implements OidcAuthStateStore {

    private final Map<String, OidcAuthState> states = new LinkedHashMap<>();

    @Override
    public synchronized void save(OidcAuthState state, Instant now, int maxPendingStates) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(now, "now");
        purgeExpired(now);
        int bound = Math.max(1, maxPendingStates);
        while (states.size() >= bound) {
            Iterator<String> iterator = states.keySet().iterator();
            if (!iterator.hasNext()) {
                break;
            }
            iterator.next();
            iterator.remove();
        }
        states.put(state.stateSha256(), state);
    }

    @Override
    public synchronized Optional<OidcAuthState> consume(String stateSha256, Instant now) {
        Objects.requireNonNull(now, "now");
        if (stateSha256 == null || stateSha256.isBlank()) {
            return Optional.empty();
        }
        OidcAuthState state = states.remove(stateSha256);
        if (state == null || !state.expiresAt().isAfter(now)) {
            return Optional.empty();
        }
        return Optional.of(state);
    }

    @Override
    public synchronized boolean cancel(
        String stateSha256,
        String browserBindingSha256,
        Instant now
    ) {
        Objects.requireNonNull(now, "now");
        if (stateSha256 == null || browserBindingSha256 == null) {
            return false;
        }
        OidcAuthState state = states.get(stateSha256);
        if (state == null) {
            return false;
        }
        if (!state.expiresAt().isAfter(now)) {
            states.remove(stateSha256);
            return false;
        }
        if (!MessageDigest.isEqual(
            browserBindingSha256.getBytes(StandardCharsets.US_ASCII),
            state.browserBindingSha256().getBytes(StandardCharsets.US_ASCII))) {
            return false;
        }
        states.remove(stateSha256);
        return true;
    }

    @Override
    public synchronized int deleteExpired(Instant now) {
        Objects.requireNonNull(now, "now");
        int before = states.size();
        purgeExpired(now);
        return before - states.size();
    }

    private void purgeExpired(Instant now) {
        states.values().removeIf(state -> !state.expiresAt().isAfter(now));
    }
}
