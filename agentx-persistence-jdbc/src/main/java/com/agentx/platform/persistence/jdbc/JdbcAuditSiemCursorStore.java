package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.audit.AuditSiemCursorStore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * JDBC single-row lease plus durable forward cursor for automatic SIEM
 * delivery. The conditional UPDATE is the cross-instance mutual exclusion
 * primitive, so two schedulers cannot deliver the same unexpired lease.
 */
public final class JdbcAuditSiemCursorStore implements AuditSiemCursorStore {

    private static final String ROW_ID = "default";
    private static final int MAX_OWNER_LENGTH = 128;
    private static final int MAX_CURSOR_LENGTH = 512;

    private final JdbcTemplate jdbc;

    public JdbcAuditSiemCursorStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public Optional<ClaimedCursor> tryClaim(String owner, Instant now, Instant leaseUntil) {
        requireOwner(owner);
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(leaseUntil, "leaseUntil");
        if (!leaseUntil.isAfter(now)) {
            throw new IllegalArgumentException("leaseUntil must be after now");
        }
        long nowMillis = now.toEpochMilli();
        try {
            jdbc.update(
                "INSERT INTO agentx_audit_siem_cursor (id, updated_at) VALUES (?, ?)",
                ROW_ID, nowMillis);
        } catch (DataIntegrityViolationException alreadyExists) {
            // The singleton row is created once; later claims only take the lease.
        }
        int claimed = jdbc.update(
            """
                UPDATE agentx_audit_siem_cursor
                   SET locked_by = ?, locked_until = ?
                 WHERE id = ?
                   AND (locked_by IS NULL OR locked_until IS NULL OR locked_until <= ?)
                """,
            owner, leaseUntil.toEpochMilli(), ROW_ID, nowMillis);
        if (claimed == 0) {
            return Optional.empty();
        }
        String cursor = jdbc.query(
            "SELECT cursor_token FROM agentx_audit_siem_cursor WHERE id = ?",
            resultSet -> resultSet.next() ? resultSet.getString(1) : null,
            ROW_ID
        );
        return Optional.of(new ClaimedCursor(cursor));
    }

    @Override
    public boolean complete(String owner, String cursorToken, Instant now) {
        requireOwner(owner);
        if (cursorToken == null || cursorToken.isBlank()
            || cursorToken.length() > MAX_CURSOR_LENGTH) {
            throw new IllegalArgumentException("cursorToken is invalid");
        }
        Objects.requireNonNull(now, "now");
        return jdbc.update(
            """
                UPDATE agentx_audit_siem_cursor
                   SET cursor_token = ?, updated_at = ?,
                       locked_by = NULL, locked_until = NULL
                 WHERE id = ? AND locked_by = ? AND locked_until > ?
                """,
            cursorToken, now.toEpochMilli(), ROW_ID, owner, now.toEpochMilli()
        ) == 1;
    }

    @Override
    public void release(String owner, Instant now) {
        requireOwner(owner);
        Objects.requireNonNull(now, "now");
        jdbc.update(
            """
                UPDATE agentx_audit_siem_cursor
                   SET updated_at = ?, locked_by = NULL, locked_until = NULL
                 WHERE id = ? AND locked_by = ?
                """,
            now.toEpochMilli(), ROW_ID, owner
        );
    }

    @Override
    public Optional<CursorStatus> status() {
        return jdbc.query(
            """
                SELECT cursor_token, locked_by, locked_until, updated_at
                  FROM agentx_audit_siem_cursor
                 WHERE id = ?
                """,
            resultSet -> {
                if (!resultSet.next()) {
                    return Optional.empty();
                }
                long lockedUntilValue = resultSet.getLong("locked_until");
                Instant lockedUntil = resultSet.wasNull()
                    ? null : Instant.ofEpochMilli(lockedUntilValue);
                long updatedAtValue = resultSet.getLong("updated_at");
                Instant updatedAt = resultSet.wasNull()
                    ? null : Instant.ofEpochMilli(updatedAtValue);
                return Optional.of(new CursorStatus(
                    resultSet.getString("cursor_token"),
                    resultSet.getString("locked_by"),
                    lockedUntil,
                    updatedAt
                ));
            },
            ROW_ID
        );
    }

    @Override
    public boolean reset(Instant now) {
        Objects.requireNonNull(now, "now");
        try {
            jdbc.update(
                "INSERT INTO agentx_audit_siem_cursor (id, updated_at) VALUES (?, ?)",
                ROW_ID, now.toEpochMilli());
        } catch (DataIntegrityViolationException alreadyExists) {
            // The singleton row is created on first claim/reset.
        }
        return jdbc.update(
            """
                UPDATE agentx_audit_siem_cursor
                   SET cursor_token = NULL, updated_at = ?,
                       locked_by = NULL, locked_until = NULL
                 WHERE id = ?
                   AND (locked_by IS NULL OR locked_until IS NULL OR locked_until <= ?)
                """,
            now.toEpochMilli(), ROW_ID, now.toEpochMilli()
        ) == 1;
    }

    private static void requireOwner(String owner) {
        if (owner == null || owner.isBlank() || owner.length() > MAX_OWNER_LENGTH) {
            throw new IllegalArgumentException("owner is invalid");
        }
    }
}
