package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.metrics.ModelCostSummary;
import com.agentx.platform.core.pricing.ModelCost;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class JdbcModelCostSummaryStoreTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void aggregatesOnlyInWindowModelCostEventsByModelAndCurrency() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:model_cost_"
            + UUID.randomUUID().toString().replace("-", "")
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        new JdbcSchemaMigrator(
            dataSource, jdbc,
            new TransactionTemplate(new DataSourceTransactionManager(dataSource)),
            Clock.systemUTC()).migrate();
        insertRun(jdbc, "run-cost", "tenant-a");
        insertCost(jdbc, "run-cost", 1, 100, cost("m1", "USD", 100, 50, "0.01", "0.02", "0.03"));
        insertCost(jdbc, "run-cost", 2, 200, cost("m1", "USD", 200, 100, "0.02", "0.04", "0.06"));
        insertCost(jdbc, "run-cost", 3, 300, cost("m2", "EUR", 10, 20, "0.10", "1.15", "1.25"));
        insertCost(jdbc, "run-cost", 4, 400, cost("ignored", "USD", 999, 999, "9", "9", "18"));

        JdbcModelCostSummaryStore store =
            new JdbcModelCostSummaryStore(jdbc, JSON);
        ModelCostSummary summary = store.summarize(
            Instant.ofEpochMilli(0), Instant.ofEpochMilli(350));

        assertFalse(summary.truncated());
        assertEquals(3, summary.events());
        assertEquals(2, summary.models().size());
        var first = summary.models().get(0);
        assertEquals("m1", first.modelName());
        assertEquals("USD", first.currency());
        assertEquals(2, first.events());
        assertEquals(300, first.inputTokens());
        assertEquals(150, first.outputTokens());
        assertEquals(new BigDecimal("0.03"), first.inputCost());
        assertEquals(new BigDecimal("0.06"), first.outputCost());
        assertEquals(new BigDecimal("0.09"), first.totalCost());
        var second = summary.models().get(1);
        assertEquals("m2", second.modelName());
        assertEquals("EUR", second.currency());
        assertEquals(1, second.events());
        assertEquals(new BigDecimal("1.25"), second.totalCost());
        assertEquals(new BigDecimal("0.09"), summary.totalByCurrency().get("USD"));
        assertEquals(new BigDecimal("1.25"), summary.totalByCurrency().get("EUR"));
    }

    private static ModelCost cost(
        String model, String currency, long inputTokens, long outputTokens,
        String inputCost, String outputCost, String totalCost
    ) {
        return new ModelCost(
            "call-" + model + "-" + inputTokens, model, currency,
            BigDecimal.ZERO, BigDecimal.ZERO, inputTokens, outputTokens,
            new BigDecimal(inputCost), new BigDecimal(outputCost), new BigDecimal(totalCost));
    }

    private static void insertCost(
        JdbcTemplate jdbc, String runId, long sequence, long occurredAt, ModelCost cost
    ) {
        try {
            jdbc.update(
                "INSERT INTO agentx_run_event (run_id, sequence, type, occurred_at, data_json) "
                    + "VALUES (?, ?, 'model.cost', ?, ?)",
                runId, sequence, occurredAt, JSON.writeValueAsString(cost));
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void insertRun(JdbcTemplate jdbc, String runId, String tenantId) {
        String sessionId = "session-" + runId;
        jdbc.update("""
            INSERT INTO agentx_session
                (session_id, tenant_id, workspace_id, external_user_id, agent_id,
                 title, context_json, created_at, updated_at)
            VALUES (?, ?, 'workspace-1', 'alice', 'agent-1', 'chat', '{}', 1, 1)
            """, sessionId, tenantId);
        jdbc.update("""
            INSERT INTO agentx_run
                (run_id, session_id, tenant_id, workspace_id, external_user_id, agent_id,
                 input_text, status, version, created_at)
            VALUES (?, ?, ?, 'workspace-1', 'alice', 'agent-1', 'hello', 'SUCCEEDED', 0, 1)
            """, runId, sessionId, tenantId);
    }
}
