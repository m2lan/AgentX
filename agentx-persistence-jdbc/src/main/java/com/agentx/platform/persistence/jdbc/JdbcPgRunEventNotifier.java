package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.event.RunEventNotifier;
import org.springframework.jdbc.datasource.DataSourceUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Transactional PostgreSQL wake-up hint for appended run events.
 *
 * <p>{@code SELECT pg_notify('agentx_run_event', ?)} runs on the connection
 * bound to the event transaction, so PostgreSQL delivers the notification only
 * when that transaction commits and delivers nothing on rollback. The payload
 * is strictly the run id: never the event type, text, delta, prompt, tool
 * arguments or any other event content.</p>
 *
 * <p>The notification is only a latency hint. Any failure is contained: when
 * a savepoint can be established the failed statement is rolled back to it so
 * the surrounding event transaction still commits; otherwise the failure is
 * swallowed and polling remains authoritative. This class never throws.</p>
 */
public final class JdbcPgRunEventNotifier implements RunEventNotifier {

    /** PostgreSQL notification channel used for run-event wake-ups. */
    public static final String CHANNEL = "agentx_run_event";

    private static final Logger LOG =
        Logger.getLogger(JdbcPgRunEventNotifier.class.getName());
    private static final String NOTIFY_SQL =
        "SELECT pg_notify('" + CHANNEL + "', ?)";

    private final DataSource dataSource;

    public JdbcPgRunEventNotifier(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public void runEventAppended(String runId) {
        if (runId == null || runId.isBlank()) {
            return;
        }
        Connection connection = null;
        try {
            connection = DataSourceUtils.getConnection(dataSource);
            Savepoint savepoint = beginSavepoint(connection);
            try (PreparedStatement statement = connection.prepareStatement(NOTIFY_SQL)) {
                statement.setString(1, runId);
                statement.execute();
            } catch (SQLException | RuntimeException failure) {
                rollbackToSavepoint(connection, savepoint);
                LOG.log(Level.FINE,
                    "Run event NOTIFY failed; persisted events and SSE polling remain authoritative",
                    failure);
                return;
            }
            releaseSavepoint(connection, savepoint);
        } catch (RuntimeException failure) {
            LOG.log(Level.FINE,
                "Run event NOTIFY could not run in the event transaction; polling remains authoritative",
                failure);
        } finally {
            if (connection != null) {
                DataSourceUtils.releaseConnection(connection, dataSource);
            }
        }
    }

    private static Savepoint beginSavepoint(Connection connection) {
        try {
            if (!connection.getAutoCommit()) {
                return connection.setSavepoint();
            }
        } catch (SQLException | RuntimeException ignored) {
            // Without a savepoint a rejected NOTIFY is still swallowed below.
        }
        return null;
    }

    private static void rollbackToSavepoint(Connection connection, Savepoint savepoint) {
        if (savepoint == null) {
            return;
        }
        try {
            connection.rollback(savepoint);
        } catch (SQLException | RuntimeException ignored) {
            // The connection is already unusable; the event transaction owns its fate.
        }
    }

    private static void releaseSavepoint(Connection connection, Savepoint savepoint) {
        if (savepoint == null) {
            return;
        }
        try {
            connection.releaseSavepoint(savepoint);
        } catch (SQLException | RuntimeException ignored) {
            // Releasing is an optimization; commit will release it anyway.
        }
    }
}
