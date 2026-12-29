package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.metrics.ModelCostLine;
import com.agentx.platform.core.metrics.ModelCostSummary;
import com.agentx.platform.core.metrics.ModelCostSummaryStore;
import com.agentx.platform.core.pricing.ModelCost;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Aggregates the existing model.cost run events in one bounded time window.
 * It reads only accounting fields from data_json; prompts, results, user
 * identities and approval arguments are never selected or returned.
 */
public final class JdbcModelCostSummaryStore implements ModelCostSummaryStore {

    public static final int MAX_EVENTS = 100_000;

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcModelCostSummaryStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.json = Objects.requireNonNull(json, "json");
    }

    @Override
    public ModelCostSummary summarize(Instant from, Instant to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return summarizeQuery(
            """
                SELECT data_json FROM agentx_run_event
                 WHERE type = 'model.cost' AND occurred_at >= ? AND occurred_at < ?
                 ORDER BY occurred_at, run_id, sequence
                 LIMIT ?
                """,
            from, to);
    }

    @Override
    public ModelCostSummary summarize(
        String tenantId,
        String workspaceId,
        Instant from,
        Instant to
    ) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        List<String> payloads = jdbc.query(
            """
                SELECT e.data_json FROM agentx_run_event e
                JOIN agentx_run r ON r.run_id = e.run_id
                 WHERE e.type = 'model.cost' AND e.occurred_at >= ? AND e.occurred_at < ?
                   AND r.tenant_id = ? AND r.workspace_id = ?
                 ORDER BY e.occurred_at, e.run_id, e.sequence
                 LIMIT ?
                """,
            (resultSet, rowNumber) -> resultSet.getString(1),
            from.toEpochMilli(), to.toEpochMilli(), tenantId, workspaceId, MAX_EVENTS + 1
        );
        return aggregate(payloads, from, to, tenantId, workspaceId);
    }

    private ModelCostSummary summarizeQuery(String sql, Instant from, Instant to) {
        List<String> payloads = jdbc.query(
            sql,
            (resultSet, rowNumber) -> resultSet.getString(1),
            from.toEpochMilli(), to.toEpochMilli(), MAX_EVENTS + 1
        );
        return aggregate(payloads, from, to, null, null);
    }

    private ModelCostSummary aggregate(
        List<String> payloads,
        Instant from,
        Instant to,
        String tenantId,
        String workspaceId
    ) {
        boolean truncated = payloads.size() > MAX_EVENTS;
        int count = Math.min(payloads.size(), MAX_EVENTS);
        TreeMap<Key, Accumulator> groups = new TreeMap<>();
        long events = 0;
        for (int index = 0; index < count; index++) {
            ModelCost cost;
            try {
                cost = json.readValue(payloads.get(index), ModelCost.class);
            } catch (Exception failure) {
                throw new IllegalStateException("Stored model.cost event is not valid", failure);
            }
            groups.computeIfAbsent(
                new Key(cost.modelName(), cost.currency()), ignored -> new Accumulator())
                .add(cost);
            events++;
        }
        List<ModelCostLine> lines = new ArrayList<>();
        TreeMap<String, BigDecimal> totals = new TreeMap<>();
        for (Map.Entry<Key, Accumulator> entry : groups.entrySet()) {
            Accumulator value = entry.getValue();
            lines.add(new ModelCostLine(
                entry.getKey().modelName(), entry.getKey().currency(),
                value.events, value.inputTokens, value.outputTokens,
                value.inputCost, value.outputCost, value.totalCost));
            totals.merge(entry.getKey().currency(), value.totalCost, BigDecimal::add);
        }
        return new ModelCostSummary(truncated, events, lines, totals);
    }

    private record Key(String modelName, String currency) implements Comparable<Key> {
        @Override
        public int compareTo(Key other) {
            int byModel = modelName.compareTo(other.modelName);
            return byModel != 0 ? byModel : currency.compareTo(other.currency);
        }
    }

    private static final class Accumulator {
        private long events;
        private long inputTokens;
        private long outputTokens;
        private BigDecimal inputCost = BigDecimal.ZERO;
        private BigDecimal outputCost = BigDecimal.ZERO;
        private BigDecimal totalCost = BigDecimal.ZERO;

        private void add(ModelCost cost) {
            events++;
            inputTokens += cost.inputTokens();
            outputTokens += cost.outputTokens();
            inputCost = inputCost.add(cost.inputCost());
            outputCost = outputCost.add(cost.outputCost());
            totalCost = totalCost.add(cost.totalCost());
        }
    }
}
