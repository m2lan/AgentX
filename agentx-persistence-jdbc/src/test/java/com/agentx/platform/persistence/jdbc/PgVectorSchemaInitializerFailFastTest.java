package com.agentx.platform.persistence.jdbc;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PgVectorSchemaInitializerFailFastTest {

    @Test
    void rejectsNonPostgresDatasource() {
        JdbcDataSource h2 = new JdbcDataSource();
        h2.setURL("jdbc:h2:mem:pgvector_failfast;MODE=PostgreSQL;"
            + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        h2.setUser("sa");
        h2.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(h2);
        TransactionTemplate transactions =
            new TransactionTemplate(new DataSourceTransactionManager(h2));
        PgVectorIndexConfig config =
            new PgVectorIndexConfig(8, 16, 64, 100, true, 20_000, true);
        PgVectorSchemaInitializer initializer = new PgVectorSchemaInitializer(
            h2, jdbc, transactions, JsonMapper.builder().build(), config);

        IllegalStateException error = assertThrows(
            IllegalStateException.class, () -> initializer.initialize(8));

        assertTrue(error.getMessage().contains("PostgreSQL"), error.getMessage());
        assertTrue(error.getMessage().contains("refusing to fall back to jdbc"),
            error.getMessage());
    }

    @Test
    void rejectsNonPositiveOrMismatchedDimensions() {
        assertThrows(IllegalArgumentException.class,
            () -> new PgVectorIndexConfig(0, 16, 64, 100, true, 20_000, true));
        assertThrows(IllegalArgumentException.class,
            () -> new PgVectorIndexConfig(8, 1, 64, 100, true, 20_000, true));
        assertThrows(IllegalArgumentException.class,
            () -> new PgVectorIndexConfig(8, 16, 3, 100, true, 20_000, true));
        assertThrows(IllegalArgumentException.class,
            () -> new PgVectorIndexConfig(8, 16, 64, 0, true, 20_000, true));
        assertThrows(IllegalArgumentException.class,
            () -> new PgVectorIndexConfig(8, 16, 64, 100, true, 0, true));
    }
}
