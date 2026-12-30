package com.agentx.platform.persistence.jdbc;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchemaMigrationTest {

    @Test
    void upgradesV03SqliteDatabaseInPlace(@TempDir Path directory) {
        String url = "jdbc:sqlite:" + directory.resolve("legacy.db").toAbsolutePath()
            .toString().replace('\\', '/');
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        apply(dataSource, "db/migration/V1__durable_async_runs.sql");
        jdbc.update(
            """
                INSERT INTO agentx_session
                    (session_id, tenant_id, workspace_id, external_user_id, agent_id,
                     title, context_json, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            "sess_sqlite", "tenant-a", "workspace-1", "alice", "agent-1",
            "legacy", "{}", 1L, 1L
        );
        jdbc.update(
            """
                INSERT INTO agentx_run
                    (run_id, session_id, tenant_id, workspace_id, external_user_id, agent_id,
                     input_text, status, reply, error, version, created_at, completed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            "run_sqlite", "sess_sqlite", "tenant-a", "workspace-1", "alice", "agent-1",
            "hello", "SUCCEEDED", "sqlite reply", null, 0L, 1L, 2L
        );
        jdbc.update(
            "INSERT INTO agentx_run_event (run_id, sequence, type, occurred_at, text, error) "
                + "VALUES (?, ?, ?, ?, ?, ?)",
            "run_sqlite", 1L, "run.completed", 2L, "sqlite reply", null
        );

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION,
            new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC()).migrate());

        JdbcTemplate reopened = new JdbcTemplate(new DriverManagerDataSource(url));
        assertEquals("sqlite reply", reopened.queryForObject(
            "SELECT reply FROM agentx_run WHERE run_id = ?", String.class, "run_sqlite"));
        assertTrue(columnExists(reopened, "agentx_run_event", "data_json"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(reopened));
    }

    @Test
    void freshDatabaseRunsAllMigrationsAndIsIdempotent() {
        Env env = env("fresh");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
        assertTrue(columnExists(env.jdbc(), "agentx_run", "lease_owner"));
        assertTrue(columnExists(env.jdbc(), "agentx_run", "lease_expires_at"));
        assertTrue(columnExists(env.jdbc(), "agentx_run", "attempts"));
        assertTrue(columnExists(env.jdbc(), "agentx_run", "roles_json"));
        assertTrue(columnExists(env.jdbc(), "agentx_run_event", "data_json"));
        assertTrue(tableExists(env.jdbc(), "agentx_run_idempotency"));
        assertTrue(tableExists(env.jdbc(), "agentx_tool_approval"));
        assertTrue(tableExists(env.jdbc(), "agentx_quota_window"));
        assertTrue(tableExists(env.jdbc(), "agentx_cost_window"));
        assertTrue(tableExists(env.jdbc(), "agentx_oauth_authorization_state"));
        assertTrue(tableExists(env.jdbc(), "agentx_oauth_user_connection"));
        assertTrue(tableExists(env.jdbc(), "agentx_audit_siem_cursor"));
        assertTrue(tableExists(env.jdbc(), "agentx_tool_approval_vote"));
        assertTrue(columnExists(env.jdbc(), "agentx_tool_approval", "decision_reason"));
        assertTrue(columnExists(env.jdbc(), "agentx_tool_approval_vote", "reason"));
        assertTrue(tableExists(env.jdbc(), "agentx_agent_definition"));
        assertTrue(tableExists(env.jdbc(), "agentx_agent_version"));
        assertTrue(tableExists(env.jdbc(), "agentx_write_execution"));
        assertTrue(tableExists(env.jdbc(), "agentx_approval_checkpoint"));
        assertTrue(tableExists(env.jdbc(), "agentx_console_session"));
        assertTrue(tableExists(env.jdbc(), "agentx_console_admin_audit"));
        assertTrue(tableExists(env.jdbc(), "agentx_console_login_rate_limit"));
        assertTrue(tableExists(env.jdbc(), "agentx_delivery_status"));
        assertTrue(tableExists(env.jdbc(), "agentx_oidc_auth_state"));
        assertTrue(columnExists(env.jdbc(), "agentx_oidc_auth_state", "state_sha256"));
        assertTrue(columnExists(env.jdbc(), "agentx_oidc_auth_state", "nonce"));
        assertTrue(columnExists(env.jdbc(), "agentx_oidc_auth_state", "code_verifier"));
        assertTrue(columnExists(env.jdbc(), "agentx_oidc_auth_state", "redirect_uri"));
        assertTrue(columnExists(
            env.jdbc(), "agentx_oidc_auth_state", "browser_binding_sha256"));
        assertTrue(columnExists(env.jdbc(), "agentx_oidc_auth_state", "expires_at"));
        assertTrue(tableExists(env.jdbc(), "agentx_connector_access_policy"));
        assertTrue(tableExists(env.jdbc(), "agentx_connector_access_policy_version"));
        assertTrue(tableExists(env.jdbc(), "agentx_knowledge_base"));
        assertTrue(tableExists(env.jdbc(), "agentx_knowledge_document"));
        assertTrue(tableExists(env.jdbc(), "agentx_knowledge_chunk"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_document", "raw_content_blob"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_chunk", "parent_chunk_id"));
        assertTrue(tableExists(env.jdbc(), "agentx_knowledge_base_role"));
        assertTrue(tableExists(env.jdbc(), "agentx_knowledge_chunk_index"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_chunk_index", "embedding_json"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_chunk_index", "term_counts_json"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_chunk_index", "search_tokens"));
        assertTrue(columnExists(env.jdbc(), "agentx_agent_definition", "knowledge_config_json"));
        assertTrue(columnExists(env.jdbc(), "agentx_agent_version", "knowledge_config_json"));
        assertTrue(columnExists(env.jdbc(), "agentx_write_execution", "idempotency_key"));
        assertTrue(columnExists(env.jdbc(), "agentx_write_execution", "failure_class"));
        assertTrue(columnExists(env.jdbc(), "agentx_write_execution", "resolved_by"));
        assertTrue(columnExists(env.jdbc(), "agentx_approval_checkpoint", "agent_version"));
        assertTrue(columnExists(env.jdbc(), "agentx_approval_checkpoint", "confirmed_result_digest"));
        assertTrue(columnExists(env.jdbc(), "agentx_run", "agent_version"));
        assertTrue(columnExists(env.jdbc(), "agentx_agent_definition", "status"));
    }

    @Test
    void upgradesV05DatabaseByApplyingTheQuotaWindowMigration() {
        Env env = env("v05-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        env.jdbc().execute("DROP TABLE agentx_quota_window");
        env.jdbc().execute("ALTER TABLE agentx_tool_approval DROP COLUMN decision_reason");
        env.jdbc().execute("ALTER TABLE agentx_tool_approval_vote DROP COLUMN reason");
        dropManagedAgentSchema(env.jdbc());
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 5 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_quota_window"));
        assertTrue(tableExists(env.jdbc(), "agentx_cost_window"));
        assertTrue(tableExists(env.jdbc(), "agentx_oauth_authorization_state"));
        assertTrue(tableExists(env.jdbc(), "agentx_oauth_user_connection"));
        assertTrue(tableExists(env.jdbc(), "agentx_audit_siem_cursor"));
        assertTrue(tableExists(env.jdbc(), "agentx_tool_approval_vote"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV08DatabaseByAddingSiemDeliveryCursor() {
        Env env = env("v08-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        env.jdbc().execute("DROP TABLE agentx_audit_siem_cursor");
        env.jdbc().execute("ALTER TABLE agentx_tool_approval DROP COLUMN decision_reason");
        env.jdbc().execute("ALTER TABLE agentx_tool_approval_vote DROP COLUMN reason");
        dropManagedAgentSchema(env.jdbc());
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 8 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_audit_siem_cursor"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV09DatabaseByAddingApprovalVoteQuorum() {
        Env env = env("v09-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        env.jdbc().execute("DROP TABLE agentx_tool_approval_vote");
        env.jdbc().execute("ALTER TABLE agentx_tool_approval DROP COLUMN decision_reason");
        dropManagedAgentSchema(env.jdbc());
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 9 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_tool_approval_vote"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void recordsMigrationChecksumsAndRefusesModifiedHistory() {
        Env env = env("checksums");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        assertEquals(migrationResourceCount(), (int) env.jdbc().queryForObject(
            "SELECT COUNT(*) FROM agentx_schema_migration_history", Integer.class));
        String original = env.jdbc().queryForObject(
            "SELECT checksum FROM agentx_schema_migration_history WHERE version = 1",
            String.class);
        assertEquals(64, original.length());
        assertTrue(original.matches("[0-9a-f]{64}"));

        env.jdbc().update(
            "UPDATE agentx_schema_migration_history SET checksum = ? WHERE version = 1",
            "0".repeat(64));
        IllegalStateException mismatch = assertThrows(
            IllegalStateException.class, () -> env.migrator().migrate());
        assertTrue(mismatch.getMessage().contains("checksum mismatch"));

        env.jdbc().update(
            "UPDATE agentx_schema_migration_history SET checksum = ? WHERE version = 1",
            original);
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
    }

    @Test
    void backfillsAMissingChecksumRowWithoutChangingExistingRows() {
        Env env = env("checksum-backfill");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        String original = env.jdbc().queryForObject(
            "SELECT checksum FROM agentx_schema_migration_history WHERE version = 1",
            String.class);
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertEquals(original, env.jdbc().queryForObject(
            "SELECT checksum FROM agentx_schema_migration_history WHERE version = 1",
            String.class));
        assertEquals(migrationResourceCount(), (int) env.jdbc().queryForObject(
            "SELECT COUNT(*) FROM agentx_schema_migration_history", Integer.class));
    }

    @Test
    void upgradesV11DatabaseByAddingApprovalDecisionReasons() {
        Env env = env("v11-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        env.jdbc().execute("ALTER TABLE agentx_tool_approval DROP COLUMN decision_reason");
        env.jdbc().execute("ALTER TABLE agentx_tool_approval_vote DROP COLUMN reason");
        dropManagedAgentSchema(env.jdbc());
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 11 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(columnExists(env.jdbc(), "agentx_tool_approval", "decision_reason"));
        assertTrue(columnExists(env.jdbc(), "agentx_tool_approval_vote", "reason"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV12DatabaseByAddingManagedAgentTablesAndRunVersion() {
        Env env = env("v12-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        dropManagedAgentSchema(env.jdbc());
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 12 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_agent_definition"));
        assertTrue(tableExists(env.jdbc(), "agentx_agent_version"));
        assertTrue(columnExists(env.jdbc(), "agentx_run", "agent_version"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV13DatabaseByAddingWriteExecutionLedger() {
        Env env = env("v13-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        dropAgentKnowledgeBindings(env.jdbc());
        env.jdbc().execute("DROP TABLE agentx_write_execution");
        env.jdbc().execute("ALTER TABLE agentx_agent_definition DROP COLUMN status");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 14");
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 13 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_write_execution"));
        assertTrue(columnExists(env.jdbc(), "agentx_write_execution", "approval_id"));
        assertTrue(columnExists(env.jdbc(), "agentx_write_execution", "attempt_count"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV14DatabaseByAddingApprovalResumeCheckpoint() {
        Env env = env("v14-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        dropAgentKnowledgeBindings(env.jdbc());
        env.jdbc().execute("DROP TABLE agentx_approval_checkpoint");
        env.jdbc().execute("ALTER TABLE agentx_agent_definition DROP COLUMN status");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 15");
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 14 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_approval_checkpoint"));
        assertTrue(columnExists(env.jdbc(), "agentx_approval_checkpoint", "agent_version"));
        assertTrue(columnExists(env.jdbc(), "agentx_approval_checkpoint", "claimed_by"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV15DatabaseByAddingConsoleSessionsAndAdminAudit() {
        Env env = env("v15-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        dropAgentKnowledgeBindings(env.jdbc());
        env.jdbc().execute("DROP TABLE agentx_console_session");
        env.jdbc().execute("DROP TABLE agentx_console_admin_audit");
        env.jdbc().execute("ALTER TABLE agentx_agent_definition DROP COLUMN status");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 16");
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 15 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_console_session"));
        assertTrue(tableExists(env.jdbc(), "agentx_console_admin_audit"));
        assertTrue(columnExists(env.jdbc(), "agentx_console_session", "roles"));
        assertTrue(columnExists(env.jdbc(), "agentx_console_admin_audit", "action"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV16DatabaseByAddingPolicyVersionsAndAgentLifecycle() {
        Env env = env("v16-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        dropAgentKnowledgeBindings(env.jdbc());
        env.jdbc().execute("DROP TABLE agentx_connector_access_policy_version");
        env.jdbc().execute("DROP TABLE agentx_connector_access_policy");
        env.jdbc().execute("ALTER TABLE agentx_agent_definition DROP COLUMN status");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 17");
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 16 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_connector_access_policy"));
        assertTrue(tableExists(env.jdbc(), "agentx_connector_access_policy_version"));
        assertTrue(columnExists(env.jdbc(), "agentx_agent_definition", "status"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV17DatabaseByAddingKnowledgeBaseDocumentAndChunkTables() {
        Env env = env("v17-knowledge-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        dropAgentKnowledgeBindings(env.jdbc());
        env.jdbc().execute("DROP TABLE agentx_knowledge_chunk");
        env.jdbc().execute("DROP TABLE agentx_knowledge_document");
        env.jdbc().execute("DROP TABLE agentx_knowledge_base");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 18");
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 17 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_knowledge_base"));
        assertTrue(tableExists(env.jdbc(), "agentx_knowledge_document"));
        assertTrue(tableExists(env.jdbc(), "agentx_knowledge_chunk"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_base", "allowed_roles_json"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_base", "embedding_model"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_document", "content_sha256"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_document", "lease_expires_at"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_chunk", "locator"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_chunk", "token_estimate"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV18DatabaseByAddingRolePrefilterAndSearchIndexTables() {
        Env env = env("v18-search-index-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        dropAgentKnowledgeBindings(env.jdbc());
        env.jdbc().execute("DROP TABLE agentx_knowledge_chunk_index");
        env.jdbc().execute("DROP TABLE agentx_knowledge_base_role");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 19");
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 18 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_knowledge_base_role"));
        assertTrue(tableExists(env.jdbc(), "agentx_knowledge_chunk_index"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_chunk_index", "enabled"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_chunk_index", "embedding_model"));
        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_chunk_index", "content_sha256"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV19DatabaseByAddingAgentKnowledgeBindings() {
        Env env = env("v19-knowledge-bindings-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        env.jdbc().execute(
            "ALTER TABLE agentx_agent_definition DROP COLUMN knowledge_config_json");
        env.jdbc().execute(
            "ALTER TABLE agentx_agent_version DROP COLUMN knowledge_config_json");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 20");
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 19 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(columnExists(
            env.jdbc(), "agentx_agent_definition", "knowledge_config_json"));
        assertTrue(columnExists(
            env.jdbc(), "agentx_agent_version", "knowledge_config_json"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV20DatabaseByAddingSharedConsoleLoginRateLimitTable() {
        Env env = env("v20-login-rate-limit-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        env.jdbc().execute("DROP TABLE agentx_console_login_rate_limit");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 21");
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 20 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_console_login_rate_limit"));
        assertTrue(columnExists(env.jdbc(), "agentx_console_login_rate_limit", "bucket_key"));
        assertTrue(columnExists(env.jdbc(), "agentx_console_login_rate_limit", "window_start_ms"));
        assertTrue(columnExists(env.jdbc(), "agentx_console_login_rate_limit", "failure_count"));
        assertTrue(columnExists(env.jdbc(), "agentx_console_login_rate_limit", "expires_at"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV21DatabaseByAddingDeliveryStatusTable() {
        Env env = env("v21-delivery-status-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        env.jdbc().execute("DROP TABLE agentx_delivery_status");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 22");
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 21 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_delivery_status"));
        assertTrue(columnExists(env.jdbc(), "agentx_delivery_status", "channel"));
        assertTrue(columnExists(env.jdbc(), "agentx_delivery_status", "tenant_id"));
        assertTrue(columnExists(env.jdbc(), "agentx_delivery_status", "workspace_id"));
        assertTrue(columnExists(env.jdbc(), "agentx_delivery_status", "last_attempt_at"));
        assertTrue(columnExists(env.jdbc(), "agentx_delivery_status", "last_success_at"));
        assertTrue(columnExists(env.jdbc(), "agentx_delivery_status", "last_status"));
        assertTrue(columnExists(env.jdbc(), "agentx_delivery_status", "consecutive_failures"));
        assertTrue(columnExists(env.jdbc(), "agentx_delivery_status", "last_error_code"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV22DatabaseByAddingOidcAuthStateTable() {
        Env env = env("v22-oidc-auth-state-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        env.jdbc().execute("DROP TABLE agentx_oidc_auth_state");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 23");
        dropSearchTokensForReapply(env.jdbc());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 22 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(tableExists(env.jdbc(), "agentx_oidc_auth_state"));
        assertTrue(columnExists(env.jdbc(), "agentx_oidc_auth_state", "state_sha256"));
        assertTrue(columnExists(env.jdbc(), "agentx_oidc_auth_state", "nonce"));
        assertTrue(columnExists(env.jdbc(), "agentx_oidc_auth_state", "code_verifier"));
        assertTrue(columnExists(env.jdbc(), "agentx_oidc_auth_state", "redirect_uri"));
        assertTrue(columnExists(
            env.jdbc(), "agentx_oidc_auth_state", "browser_binding_sha256"));
        assertTrue(columnExists(env.jdbc(), "agentx_oidc_auth_state", "expires_at"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV23SchemaByAddingKnowledgeSearchTokensColumn() {
        Env env = env("v23-search-tokens-upgrade");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        env.jdbc().execute(
            """
                INSERT INTO agentx_knowledge_chunk_index
                    (chunk_id, tenant_id, workspace_id, kb_id, document_id, enabled,
                     embedding_model, dimensions, embedding_json, token_count,
                     term_counts_json, content_sha256, indexed_at, updated_at)
                VALUES ('chk_v24', 'tenant-a', 'workspace-1', 'kb_1', 'doc_1', TRUE,
                        'contract-embedding', 2, '[1.0,0.0]', 2,
                        '{"alpha":1,"beta":1}', 'sha-v24', 1, 1)
                """);
        env.jdbc().execute(
            "ALTER TABLE agentx_knowledge_chunk_index DROP COLUMN search_tokens");
        env.jdbc().update("DELETE FROM agentx_schema_migration_history WHERE version = 24");
        env.jdbc().update("UPDATE agentx_schema_version SET version = 23 WHERE id = 1");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(columnExists(env.jdbc(), "agentx_knowledge_chunk_index", "search_tokens"));
        assertEquals(1, env.jdbc().queryForObject(
            "SELECT COUNT(*) FROM agentx_knowledge_chunk_index WHERE chunk_id = 'chk_v24'",
            Integer.class));
        assertNull(env.jdbc().queryForObject(
            "SELECT search_tokens FROM agentx_knowledge_chunk_index WHERE chunk_id = 'chk_v24'",
            String.class));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void upgradesV03SchemaWithoutLosingExistingData() {
        Env env = env("v03");
        apply(env.dataSource(), "db/migration/V1__durable_async_runs.sql");
        env.jdbc().update(
            """
                INSERT INTO agentx_session
                    (session_id, tenant_id, workspace_id, external_user_id, agent_id,
                     title, context_json, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            "sess_legacy", "tenant-a", "workspace-1", "alice", "agent-1",
            "legacy", "{}", 1L, 1L
        );
        env.jdbc().update(
            """
                INSERT INTO agentx_run
                    (run_id, session_id, tenant_id, workspace_id, external_user_id, agent_id,
                     input_text, status, reply, error, version, created_at, completed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
            "run_legacy", "sess_legacy", "tenant-a", "workspace-1", "alice", "agent-1",
            "hello", "SUCCEEDED", "legacy reply", null, 0L, 1L, 2L
        );
        env.jdbc().update(
            "INSERT INTO agentx_run_event (run_id, sequence, type, occurred_at, text, error) "
                + "VALUES (?, ?, ?, ?, ?, ?)",
            "run_legacy", 1L, "run.completed", 2L, "legacy reply", null
        );
        env.jdbc().update(
            "INSERT INTO agentx_run_idempotency "
                + "(session_id, idempotency_key, run_id, created_at) VALUES (?, ?, ?, ?)",
            "sess_legacy", "legacy-key", "run_legacy", 1L
        );

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertEquals("legacy reply",
            env.jdbc().queryForObject("SELECT reply FROM agentx_run WHERE run_id = ?",
                String.class, "run_legacy"));
        assertEquals("legacy reply",
            env.jdbc().queryForObject("SELECT text FROM agentx_run_event WHERE run_id = ?",
                String.class, "run_legacy"));
        assertNull(env.jdbc().queryForObject(
            "SELECT lease_owner FROM agentx_run WHERE run_id = ?", String.class, "run_legacy"));
        assertEquals(0, env.jdbc().queryForObject(
            "SELECT attempts FROM agentx_run WHERE run_id = ?", Integer.class, "run_legacy"));
        assertNull(env.jdbc().queryForObject(
            "SELECT data_json FROM agentx_run_event WHERE run_id = ?", String.class, "run_legacy"));
        assertEquals(0, lockCount(env.jdbc()));
    }

    @Test
    void adoptsV04AndV05SchemaAndAddsEventDataColumn() {
        Env env = env("v04");
        apply(env.dataSource(), "db/migration/V1__durable_async_runs.sql");
        apply(env.dataSource(), "db/migration/V2__run_leases.sql");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertTrue(columnExists(env.jdbc(), "agentx_run_event", "data_json"));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
    }

    @Test
    void adoptsCurrentSchemaWithoutAHistoryTable() {
        Env env = env("current");
        apply(env.dataSource(), "db/migration/V1__durable_async_runs.sql");
        apply(env.dataSource(), "db/migration/V2__run_leases.sql");
        apply(env.dataSource(), "db/migration/V3__structured_event_data.sql");

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertEquals(1, (long) env.jdbc().queryForObject(
            "SELECT COUNT(*) FROM agentx_schema_version", Long.class));
    }

    @Test
    void rejectsPreV03TimestampSchemaWithAnActionableError() {
        Env env = env("old");
        env.jdbc().execute("CREATE TABLE agentx_session (session_id VARCHAR(80) PRIMARY KEY)");
        env.jdbc().execute("CREATE TABLE agentx_run (run_id VARCHAR(80) PRIMARY KEY)");
        env.jdbc().execute("CREATE TABLE agentx_run_event (run_id VARCHAR(80) NOT NULL)");

        IllegalStateException error = assertThrows(
            IllegalStateException.class, () -> env.migrator().migrate());

        assertTrue(error.getMessage().contains("older than v0.3"));
    }

    @Test
    void rejectsADatabaseFromANewerApplicationVersion() {
        Env env = env("future");
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());
        env.jdbc().update("UPDATE agentx_schema_version SET version = 99 WHERE id = 1");

        IllegalStateException error = assertThrows(
            IllegalStateException.class, () -> env.migrator().migrate());

        assertTrue(error.getMessage().contains("newer than this application supports"));
    }

    @Test
    void stealsAnExpiredMigrationLockFromACrashedReplica() {
        Env env = env("stale-lock");
        apply(env.dataSource(), "db/migration/V1__durable_async_runs.sql");
        env.jdbc().execute(
            """
                CREATE TABLE agentx_schema_version (
                    id INT NOT NULL PRIMARY KEY,
                    version INT NOT NULL,
                    updated_at BIGINT NOT NULL,
                    locked_by VARCHAR(128),
                    locked_until BIGINT
                )
                """);
        env.jdbc().update(
            "INSERT INTO agentx_schema_version "
                + "(id, version, updated_at, locked_by, locked_until) VALUES (1, 1, 0, ?, 0)",
            "dead-replica"
        );

        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, env.migrator().migrate());

        assertEquals(0, lockCount(env.jdbc()));
        assertEquals(JdbcSchemaMigrator.CURRENT_VERSION, version(env.jdbc()));
    }

    private static Env env(String suffix) {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:migration_" + suffix + "_" + UUID.randomUUID().toString()
            .replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        return new Env(dataSource, jdbc, transactions);
    }

    private static void dropManagedAgentSchema(JdbcTemplate jdbc) {
        jdbc.execute("DROP TABLE IF EXISTS agentx_agent_version");
        jdbc.execute("DROP TABLE IF EXISTS agentx_agent_definition");
        jdbc.execute("ALTER TABLE agentx_run DROP COLUMN agent_version");
    }

    private static void dropAgentKnowledgeBindings(JdbcTemplate jdbc) {
        if (columnExists(jdbc, "agentx_agent_definition", "knowledge_config_json")) {
            jdbc.execute(
                "ALTER TABLE agentx_agent_definition DROP COLUMN knowledge_config_json");
        }
        if (columnExists(jdbc, "agentx_agent_version", "knowledge_config_json")) {
            jdbc.execute(
                "ALTER TABLE agentx_agent_version DROP COLUMN knowledge_config_json");
        }
    }

    /**
     * V24 is a plain cross-dialect ADD COLUMN and is intentionally not
     * idempotent. Older upgrade tests reset only the version row, so before
     * replaying forward migrations they must return the knowledge index to the
     * pre-V24 shape (V23 will later be the OIDC transaction migration).
     */
    private static void dropSearchTokensForReapply(JdbcTemplate jdbc) {
        if (columnExists(jdbc, "agentx_knowledge_chunk_index", "search_tokens")) {
            jdbc.execute(
                "ALTER TABLE agentx_knowledge_chunk_index DROP COLUMN search_tokens");
        }
    }

    private static int migrationResourceCount() {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                .getResources("classpath:db/migration/V*__*.sql");
            return resources.length;
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void apply(javax.sql.DataSource dataSource, String path) {
        new ResourceDatabasePopulator(new ClassPathResource(path)).execute(dataSource);
    }

    private static int version(JdbcTemplate jdbc) {
        return jdbc.queryForObject(
            "SELECT version FROM agentx_schema_version WHERE id = 1", Integer.class);
    }

    private static int lockCount(JdbcTemplate jdbc) {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM agentx_schema_version WHERE locked_by IS NOT NULL", Integer.class);
    }

    private static boolean columnExists(JdbcTemplate jdbc, String table, String column) {
        try (var connection = jdbc.getDataSource().getConnection();
             var resultSet = connection.getMetaData().getColumns(
                 connection.getCatalog(), null, "%", "%")) {
            while (resultSet.next()) {
                if (table.equalsIgnoreCase(resultSet.getString("TABLE_NAME"))
                    && column.equalsIgnoreCase(resultSet.getString("COLUMN_NAME"))) {
                    return true;
                }
            }
            return false;
        } catch (java.sql.SQLException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean tableExists(JdbcTemplate jdbc, String table) {
        try (var connection = jdbc.getDataSource().getConnection();
             var resultSet = connection.getMetaData().getTables(
                 connection.getCatalog(), null, "%", new String[]{"TABLE"})) {
            while (resultSet.next()) {
                if (table.equalsIgnoreCase(resultSet.getString("TABLE_NAME"))) {
                    return true;
                }
            }
            return false;
        } catch (java.sql.SQLException e) {
            throw new AssertionError(e);
        }
    }

    private record Env(
        JdbcDataSource dataSource,
        JdbcTemplate jdbc,
        TransactionTemplate transactions
    ) {

        private JdbcSchemaMigrator migrator() {
            return new JdbcSchemaMigrator(dataSource, jdbc, transactions, Clock.systemUTC());
        }
    }
}
