package com.agentx.platform.persistence.jdbc;

import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Small, dependency-free schema migration runner for the JDBC adapter.
 *
 * <p>Versions are additive SQL migrations under {@code db/migration}. A
 * database created before the version table existed is adopted by inspecting
 * its columns: the v0.3, v0.4/v0.5 and v0.6+ schemas become versions 1, 2 and
 * 3. Pre-v0.3 timestamp schemas are not converted automatically.</p>
 */
public final class JdbcSchemaMigrator {

    private static final List<Migration> MIGRATIONS = List.of(
        new Migration(1, "db/migration/V1__durable_async_runs.sql"),
        new Migration(2, "db/migration/V2__run_leases.sql"),
        new Migration(3, "db/migration/V3__structured_event_data.sql"),
        new Migration(4, "db/migration/V4__write_tool_approvals.sql"),
        new Migration(5, "db/migration/V5__run_role_snapshot.sql"),
        new Migration(6, "db/migration/V6__run_quota_windows.sql"),
        new Migration(7, "db/migration/V7__cost_quota_windows.sql"),
        new Migration(8, "db/migration/V8__oauth_user_connections.sql"),
        new Migration(9, "db/migration/V9__audit_siem_delivery_cursor.sql"),
        new Migration(10, "db/migration/V10__approval_votes.sql"),
        new Migration(11, "db/migration/V11__schema_migration_history.sql"),
        new Migration(12, "db/migration/V12__approval_decisions_reason.sql"),
        new Migration(13, "db/migration/V13__managed_agent_configuration.sql"),
        new Migration(14, "db/migration/V14__write_execution_ledger.sql"),
        new Migration(15, "db/migration/V15__approval_resume_checkpoint.sql"),
        new Migration(16, "db/migration/V16__console_rbac_and_audit.sql"),
        new Migration(17, "db/migration/V17__policy_versions_and_agent_lifecycle.sql"),
        new Migration(18, "db/migration/V18__knowledge_bases.sql"),
        new Migration(19, "db/migration/V19__knowledge_search_index.sql"),
        new Migration(20, "db/migration/V20__agent_knowledge_bindings.sql"),
        new Migration(21, "db/migration/V21__console_login_rate_limit.sql"),
        new Migration(22, "db/migration/V22__delivery_status.sql"),
        new Migration(23, "db/migration/V23__oidc_auth_state.sql"),
        new Migration(24, "db/migration/V24__knowledge_search_tokens.sql")
    );
    public static final int CURRENT_VERSION = 24;

    private static final Duration LOCK_TTL = Duration.ofSeconds(30);
    private static final Duration LOCK_WAIT = Duration.ofSeconds(30);
    private static final Set<String> CORE_TABLES = Set.of(
        "agentx_session", "agentx_run", "agentx_run_event", "agentx_run_idempotency");

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public JdbcSchemaMigrator(
        DataSource dataSource,
        JdbcTemplate jdbc,
        TransactionTemplate transactions,
        Clock clock
    ) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * Ensures the database is at {@link #CURRENT_VERSION}. Safe to call on
     * every startup and from several replicas: the version row is a short
     * cross-dialect lease acquired with a conditional UPDATE.
     *
     * @return the schema version after migration
     */
    public int migrate() {
        ensureVersionTable();
        ensureVersionRow();
        int version = readVersion();
        requireSupported(version);
        if (version == CURRENT_VERSION) {
            syncChecksumHistory();
            return version;
        }

        String owner = "schema-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        acquireLock(owner);
        try {
            int current = readVersion();
            requireSupported(current);
            if (current == CURRENT_VERSION) {
                syncChecksumHistory();
                return current;
            }
            for (Migration migration : MIGRATIONS) {
                if (migration.version() <= current) {
                    continue;
                }
                apply(owner, migration);
                current = migration.version();
            }
            syncChecksumHistory();
            return readVersion();
        } finally {
            releaseLock(owner);
        }
    }

    private void ensureVersionTable() {
        try {
            jdbc.execute(
                """
                    CREATE TABLE IF NOT EXISTS agentx_schema_version (
                        id           INT          NOT NULL PRIMARY KEY,
                        version      INT          NOT NULL,
                        updated_at   BIGINT       NOT NULL,
                        locked_by    VARCHAR(128),
                        locked_until BIGINT
                    )
                    """);
        } catch (DataIntegrityViolationException concurrentCreate) {
            // PostgreSQL's CREATE TABLE IF NOT EXISTS is not atomic against a
            // concurrent creator on a fresh database: the loser can fail with a
            // duplicate key on pg_type_typname_nsp_index. Once the winner's DDL
            // commits, the table is visible and safe to use.
            awaitVersionTableVisible(concurrentCreate);
        }
    }

    private void awaitVersionTableVisible(DataIntegrityViolationException cause) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (true) {
            try {
                jdbc.query("SELECT version FROM agentx_schema_version LIMIT 1",
                    (resultSet, rowNumber) -> resultSet.getInt(1));
                return;
            } catch (RuntimeException stillNotVisible) {
                if (System.nanoTime() >= deadline) {
                    throw new IllegalStateException(
                        "Concurrent schema version table creation did not become visible", cause);
                }
                try {
                    Thread.sleep(25);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted awaiting schema version table", cause);
                }
            }
        }
    }

    private void ensureVersionRow() {
        List<Integer> versions = jdbc.query(
            "SELECT version FROM agentx_schema_version WHERE id = 1",
            (resultSet, rowNumber) -> resultSet.getInt(1));
        if (!versions.isEmpty()) {
            return;
        }
        int detected = detectExistingSchemaVersion();
        try {
            jdbc.update(
                "INSERT INTO agentx_schema_version (id, version, updated_at) VALUES (1, ?, ?)",
                detected, clock.millis()
            );
        } catch (DataIntegrityViolationException concurrentInsert) {
            // Another replica created the row first; read its value next.
        }
    }

    private int readVersion() {
        Integer version = jdbc.queryForObject(
            "SELECT version FROM agentx_schema_version WHERE id = 1", Integer.class);
        if (version == null) {
            throw new IllegalStateException("agentx_schema_version row is missing");
        }
        return version;
    }

    /**
     * Records/verifies SHA-256 checksums of every migration resource after
     * normalization of line endings. Existing rows are never silently
     * repaired: a mismatch refuses startup. Missing rows are backfilled for
     * databases that just gained V11 or after a crash between V11 and the
     * first checksum sync. Checksums are baseline metadata, not a signature:
     * they detect accidental edits or resource drift, not a malicious DBA.
     */
    private void syncChecksumHistory() {
        Map<Integer, String> recorded = new HashMap<>();
        try {
            jdbc.query(
                "SELECT version, checksum FROM agentx_schema_migration_history",
                resultSet -> {
                    recorded.put(resultSet.getInt(1), resultSet.getString(2));
                });
        } catch (DataAccessException failure) {
            throw new IllegalStateException(
                "AgentX schema migration history is missing; migrate from the previous schema",
                failure);
        }
        Set<Integer> known = new HashSet<>();
        for (Migration migration : MIGRATIONS) {
            known.add(migration.version());
            String checksum = checksum(migration.resource());
            String previous = recorded.get(migration.version());
            if (previous == null) {
                try {
                    jdbc.update(
                        """
                            INSERT INTO agentx_schema_migration_history
                                (version, resource, checksum, recorded_at)
                            VALUES (?, ?, ?, ?)
                            """,
                        migration.version(), migration.resource(), checksum, clock.millis());
                } catch (DataIntegrityViolationException concurrentInsert) {
                    String stored = jdbc.queryForObject(
                        "SELECT checksum FROM agentx_schema_migration_history WHERE version = ?",
                        String.class, migration.version());
                    if (stored == null || !stored.equalsIgnoreCase(checksum)) {
                        throw checksumMismatch(migration);
                    }
                }
            } else if (!previous.equalsIgnoreCase(checksum)) {
                throw checksumMismatch(migration);
            }
        }
        for (Integer version : recorded.keySet()) {
            if (!known.contains(version)) {
                throw new IllegalStateException(
                    "AgentX migration history contains unknown version " + version);
            }
        }
    }

    private static IllegalStateException checksumMismatch(Migration migration) {
        return new IllegalStateException(
            "AgentX migration checksum mismatch for V" + migration.version()
                + "; refusing to start with modified migration resources");
    }

    private static String checksum(String resource) {
        try (InputStream input = new ClassPathResource(resource).getInputStream()) {
            String normalized = new String(input.readAllBytes(), StandardCharsets.UTF_8)
                .replace("\r\n", "\n")
                .replace('\r', '\n');
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (IOException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException(
                "Could not checksum AgentX migration resource " + resource, failure);
        }
    }

    private static void requireSupported(int version) {
        if (version < 0) {
            throw new IllegalStateException("Negative AgentX schema version: " + version);
        }
        if (version > CURRENT_VERSION) {
            throw new IllegalStateException(
                "Database schema version " + version + " is newer than this application supports ("
                    + CURRENT_VERSION + ")");
        }
    }

    private int detectExistingSchemaVersion() {
        Map<String, Set<String>> tables = databaseColumns();
        boolean anyCore = tables.keySet().stream().anyMatch(CORE_TABLES::contains);
        if (!anyCore) {
            return 0;
        }
        Set<String> presentCore = new HashSet<>(tables.keySet());
        presentCore.retainAll(CORE_TABLES);
        if (!tables.keySet().containsAll(CORE_TABLES)) {
            if (!tables.containsKey("agentx_run_idempotency")
                && presentCore.containsAll(Set.of("agentx_session", "agentx_run", "agentx_run_event"))) {
                throw unsupportedLegacySchema();
            }
            throw new IllegalStateException(
                "Unrecognized partial AgentX schema; refusing to apply automatic migrations");
        }
        Set<String> runColumns = tables.get("agentx_run");
        if (!runColumns.contains("version")) {
            throw unsupportedLegacySchema();
        }
        boolean hasLeaseOwner = runColumns.contains("lease_owner");
        boolean hasLeaseExpiry = runColumns.contains("lease_expires_at");
        boolean hasAttempts = runColumns.contains("attempts");
        if (hasLeaseOwner != hasLeaseExpiry || hasLeaseOwner != hasAttempts) {
            throw new IllegalStateException("Unrecognized partial lease columns in agentx_run");
        }
        boolean hasEventData = tables.get("agentx_run_event").contains("data_json");
        if (!hasLeaseOwner) {
            if (hasEventData) {
                throw new IllegalStateException("Unrecognized schema: event data exists without leases");
            }
            return 1;
        }
        return hasEventData ? 3 : 2;
    }

    private static IllegalStateException unsupportedLegacySchema() {
        return new IllegalStateException(
            "Unsupported AgentX schema older than v0.3 (timestamp-based storage). "
                + "Export required data and initialize a new database; automatic conversion is not provided");
    }

    private Map<String, Set<String>> databaseColumns() {
        Map<String, Set<String>> columns = new HashMap<>();
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            try (ResultSet resultSet = metadata.getColumns(
                connection.getCatalog(), null, "%", "%")) {
                while (resultSet.next()) {
                    String table = lower(resultSet.getString("TABLE_NAME"));
                    String column = lower(resultSet.getString("COLUMN_NAME"));
                    if (CORE_TABLES.contains(table)) {
                        columns.computeIfAbsent(table, ignored -> new HashSet<>()).add(column);
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not inspect AgentX database schema", e);
        }
        return columns;
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private void acquireLock(String owner) {
        long deadline = System.nanoTime() + LOCK_WAIT.toNanos();
        while (true) {
            long now = clock.millis();
            int acquired = jdbc.update(
                """
                    UPDATE agentx_schema_version
                    SET locked_by = ?, locked_until = ?
                    WHERE id = 1 AND (locked_by IS NULL OR locked_until <= ?)
                    """,
                owner, now + LOCK_TTL.toMillis(), now
            );
            if (acquired == 1) {
                return;
            }
            int version = readVersion();
            requireSupported(version);
            if (version == CURRENT_VERSION) {
                return;
            }
            if (System.nanoTime() >= deadline) {
                throw new IllegalStateException(
                    "Timed out waiting for the AgentX schema migration lock");
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for schema migration lock", e);
            }
        }
    }

    private void apply(String owner, Migration migration) {
        transactions.executeWithoutResult(status -> {
            long now = clock.millis();
            int extended = jdbc.update(
                """
                    UPDATE agentx_schema_version
                    SET locked_until = ?
                    WHERE id = 1 AND locked_by = ?
                    """,
                now + LOCK_TTL.toMillis(), owner
            );
            if (extended != 1) {
                throw new IllegalStateException(
                    "Lost AgentX schema migration lock before V" + migration.version());
            }
            Connection connection = DataSourceUtils.getConnection(dataSource);
            try {
                ScriptUtils.executeSqlScript(
                    connection, new ClassPathResource(migration.resource()));
            } finally {
                DataSourceUtils.releaseConnection(connection, dataSource);
            }
            int updated = jdbc.update(
                """
                    UPDATE agentx_schema_version
                    SET version = ?, updated_at = ?, locked_until = ?
                    WHERE id = 1 AND locked_by = ?
                    """,
                migration.version(), now, now + LOCK_TTL.toMillis(), owner
            );
            if (updated != 1) {
                throw new IllegalStateException(
                    "Lost AgentX schema migration lock while applying V" + migration.version());
            }
        });
    }

    private void releaseLock(String owner) {
        jdbc.update(
            """
                UPDATE agentx_schema_version
                SET locked_by = NULL, locked_until = NULL
                WHERE id = 1 AND locked_by = ?
                """,
            owner
        );
    }

    private record Migration(int version, String resource) {
    }
}
