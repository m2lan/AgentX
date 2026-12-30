package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.console.OidcAuthState;
import com.agentx.platform.core.console.OidcAuthStateStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cross-instance pending OIDC transaction store backed by
 * {@code agentx_oidc_auth_state} (V23). State and browser binding are stored
 * only as SHA-256 hex digests; no raw state, ID Token or Access Token is ever
 * persisted.
 *
 * <p>One-time consumption never uses {@code SELECT ... FOR UPDATE}. It reads
 * the row, then performs a single conditional {@code DELETE} and accepts the
 * transaction only when exactly one row was removed, so concurrent callbacks
 * (across instances or threads) can never both succeed. Expired rows are
 * removed in one bounded batch per cleanup call. The same code runs on
 * SQLite, H2 and PostgreSQL.</p>
 */
public final class JdbcOidcAuthStateStore implements OidcAuthStateStore {

    private static final int DEFAULT_MAX_PURGE_BATCH = 100;
    private static final int PURGE_EVERY_N_SAVES = 16;

    private final JdbcTemplate jdbc;
    private final int maxPurgeBatch;
    private final AtomicLong saves = new AtomicLong();

    public JdbcOidcAuthStateStore(JdbcTemplate jdbc) {
        this(jdbc, DEFAULT_MAX_PURGE_BATCH);
    }

    public JdbcOidcAuthStateStore(JdbcTemplate jdbc, int maxPurgeBatch) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        if (maxPurgeBatch < 1) {
            throw new IllegalArgumentException("maxPurgeBatch must be positive");
        }
        this.maxPurgeBatch = maxPurgeBatch;
    }

    @Override
    public void save(OidcAuthState state, Instant now, int maxPendingStates) {
        Objects.requireNonNull(state, "state");
        long nowMillis = Objects.requireNonNull(now, "now").toEpochMilli();
        jdbc.update(
            """
                INSERT INTO agentx_oidc_auth_state
                    (state_sha256, nonce, code_verifier, redirect_uri,
                     browser_binding_sha256, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
            state.stateSha256(),
            state.nonce(),
            state.codeVerifier(),
            state.redirectUri(),
            state.browserBindingSha256(),
            state.expiresAt().toEpochMilli()
        );
        if (saves.incrementAndGet() % PURGE_EVERY_N_SAVES == 0) {
            deleteExpired(Instant.ofEpochMilli(nowMillis));
        }
        trimToBound(Math.max(1, maxPendingStates));
    }

    @Override
    public Optional<OidcAuthState> consume(String stateSha256, Instant now) {
        long nowMillis = Objects.requireNonNull(now, "now").toEpochMilli();
        if (stateSha256 == null || stateSha256.isBlank()) {
            return Optional.empty();
        }
        List<OidcAuthState> found = jdbc.query(
            """
                SELECT state_sha256, nonce, code_verifier, redirect_uri,
                       browser_binding_sha256, expires_at
                FROM agentx_oidc_auth_state
                WHERE state_sha256 = ?
                """,
            JdbcOidcAuthStateStore::map,
            stateSha256
        );
        if (found.isEmpty()) {
            return Optional.empty();
        }
        OidcAuthState state = found.get(0);
        if (state.expiresAt().toEpochMilli() <= nowMillis) {
            jdbc.update(
                """
                    DELETE FROM agentx_oidc_auth_state
                    WHERE state_sha256 = ? AND expires_at <= ?
                    """,
                stateSha256, nowMillis);
            return Optional.empty();
        }
        int deleted = jdbc.update(
            """
                DELETE FROM agentx_oidc_auth_state
                WHERE state_sha256 = ? AND expires_at > ?
                """,
            stateSha256, nowMillis);
        return deleted == 1 ? Optional.of(state) : Optional.empty();
    }

    @Override
    public boolean cancel(
        String stateSha256,
        String browserBindingSha256,
        Instant now
    ) {
        long nowMillis = Objects.requireNonNull(now, "now").toEpochMilli();
        if (stateSha256 == null || browserBindingSha256 == null) {
            return false;
        }
        int deleted = jdbc.update(
            """
                DELETE FROM agentx_oidc_auth_state
                WHERE state_sha256 = ? AND browser_binding_sha256 = ? AND expires_at > ?
                """,
            stateSha256, browserBindingSha256, nowMillis);
        return deleted == 1;
    }

    @Override
    public int deleteExpired(Instant now) {
        long nowMillis = Objects.requireNonNull(now, "now").toEpochMilli();
        List<String> expired = jdbc.query(
            """
                SELECT state_sha256 FROM agentx_oidc_auth_state
                WHERE expires_at <= ?
                ORDER BY expires_at, state_sha256
                LIMIT ?
                """,
            (resultSet, rowNumber) -> resultSet.getString(1),
            nowMillis, maxPurgeBatch
        );
        return deleteBatch(expired, nowMillis);
    }

    private void trimToBound(int maxPendingStates) {
        Integer count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_oidc_auth_state", Integer.class);
        if (count == null || count <= maxPendingStates) {
            return;
        }
        int excess = Math.min(count - maxPendingStates, maxPurgeBatch);
        List<String> oldest = jdbc.query(
            """
                SELECT state_sha256 FROM agentx_oidc_auth_state
                ORDER BY expires_at, state_sha256
                LIMIT ?
                """,
            (resultSet, rowNumber) -> resultSet.getString(1),
            excess
        );
        deleteBatch(oldest, null);
    }

    /**
     * Deletes the given hashes in one SQL statement. When
     * {@code expiresAtOrBefore} is non-null the deletion is additionally
     * guarded by expiry so a concurrently re-inserted live row is never
     * removed by an old cleanup snapshot.
     */
    private int deleteBatch(List<String> hashes, Long expiresAtOrBefore) {
        if (hashes.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(",", Collections.nCopies(hashes.size(), "?"));
        List<Object> arguments = new ArrayList<>(hashes);
        StringBuilder sql = new StringBuilder(
            "DELETE FROM agentx_oidc_auth_state WHERE state_sha256 IN (")
            .append(placeholders)
            .append(')');
        if (expiresAtOrBefore != null) {
            sql.append(" AND expires_at <= ?");
            arguments.add(expiresAtOrBefore);
        }
        return jdbc.update(sql.toString(), arguments.toArray());
    }

    private static OidcAuthState map(ResultSet resultSet, int rowNumber) throws SQLException {
        return new OidcAuthState(
            resultSet.getString("state_sha256"),
            resultSet.getString("nonce"),
            resultSet.getString("code_verifier"),
            resultSet.getString("redirect_uri"),
            resultSet.getString("browser_binding_sha256"),
            Instant.ofEpochMilli(resultSet.getLong("expires_at"))
        );
    }
}
