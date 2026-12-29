package com.agentx.platform.persistence.jdbc;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;

/**
 * Database-dialect detection shared by the optional PostgreSQL event
 * notification features. Detection opens exactly one connection and never
 * assumes that a driver being present means the configured database is
 * PostgreSQL.
 */
public final class JdbcPostgresSupport {

    private JdbcPostgresSupport() {
    }

    /**
     * Returns true only when a live connection reports PostgreSQL. Any
     * connection or metadata failure is reported as false so callers stay on
     * the polling fallback instead of trying dialect-specific SQL.
     */
    public static boolean isPostgres(DataSource dataSource) {
        if (dataSource == null) {
            return false;
        }
        try (Connection connection = dataSource.getConnection()) {
            String product = connection.getMetaData().getDatabaseProductName();
            return product != null
                && product.toLowerCase(Locale.ROOT).contains("postgres");
        } catch (SQLException | RuntimeException failure) {
            return false;
        }
    }
}
