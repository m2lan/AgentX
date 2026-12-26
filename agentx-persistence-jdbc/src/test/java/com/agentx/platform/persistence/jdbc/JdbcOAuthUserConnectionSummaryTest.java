package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.oauth.OAuthProviderConnectionCount;
import com.agentx.platform.core.oauth.OAuthUserConnection;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JdbcOAuthUserConnectionSummaryTest {

    @Test
    void countsConnectionsByProviderWithoutIdentifiers() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:oauth_summary_"
            + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        new JdbcSchemaMigrator(
            dataSource, jdbc, transactions, Clock.systemUTC()).migrate();
        JdbcOAuthUserConnectionStore store = new JdbcOAuthUserConnectionStore(jdbc);
        Instant now = Instant.parse("2026-12-26T12:00:00Z");

        store.saveConnection(connection("crm", "alice", now));
        store.saveConnection(connection("crm", "bob", now));
        store.saveConnection(connection("billing", "alice", now));

        assertEquals(List.of(
            new OAuthProviderConnectionCount("billing", 1),
            new OAuthProviderConnectionCount("crm", 2)),
            store.countByProvider());
    }

    private static OAuthUserConnection connection(
        String provider,
        String user,
        Instant now
    ) {
        return new OAuthUserConnection(
            provider, "tenant-a", "workspace-a", "agent-a", user,
            "cipher-access", "cipher-refresh",
            now.plusSeconds(300), "scope.read", now, now);
    }
}
