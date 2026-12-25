package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.metrics.RuntimeMetricsSnapshot;
import com.agentx.platform.core.metrics.RuntimeMetricsStore;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.AbstractMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Aggregates operational counts without exposing tenant/user identifiers or
 * event content. Each query is a bounded aggregate over an indexed/durable
 * table; this is a point-in-time snapshot, not a time-series store.
 */
public final class JdbcRuntimeMetricsStore implements RuntimeMetricsStore {

    private final JdbcTemplate jdbc;

    public JdbcRuntimeMetricsStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public RuntimeMetricsSnapshot snapshot() {
        Map<String, Long> runs = countBy(
            "SELECT status, COUNT(*) FROM agentx_run GROUP BY status ORDER BY status",
            value -> value.toLowerCase(Locale.ROOT));
        Map<String, Long> toolEvents = countBy(
            """
                SELECT type, COUNT(*) FROM agentx_run_event
                WHERE type IN ('tool.call.started', 'tool.call.completed', 'tool.call.failed')
                GROUP BY type ORDER BY type
                """,
            UnaryOperator.identity());
        Map<String, Long> approvals = countBy(
            "SELECT status, COUNT(*) FROM agentx_tool_approval GROUP BY status ORDER BY status",
            value -> value.toLowerCase(Locale.ROOT));
        Map<String, Long> quotaKinds = countBy(
            "SELECT kind, COALESCE(SUM(used_count), 0) FROM agentx_quota_window "
                + "GROUP BY kind ORDER BY kind",
            UnaryOperator.identity());
        Map<String, BigDecimal> costs = sumBy(
            "SELECT currency, COALESCE(SUM(used_cost), 0) FROM agentx_cost_window "
                + "GROUP BY currency ORDER BY currency",
            UnaryOperator.identity());
        return new RuntimeMetricsSnapshot(
            runs,
            toolEvents,
            approvals,
            count("agentx_session"),
            quotaKinds.getOrDefault("run-start", 0L),
            quotaKinds.getOrDefault("tokens", 0L),
            costs,
            count("agentx_quota_window"),
            count("agentx_oauth_user_connection"),
            count("agentx_oauth_authorization_state")
        );
    }

    private Map<String, Long> countBy(String sql, UnaryOperator<String> keyMapper) {
        List<Map.Entry<String, Long>> rows = jdbc.query(
            sql,
            (resultSet, rowNumber) -> new AbstractMap.SimpleImmutableEntry<>(
                keyMapper.apply(resultSet.getString(1)), resultSet.getLong(2))
        );
        Map<String, Long> result = new LinkedHashMap<>();
        for (Map.Entry<String, Long> row : rows) {
            result.put(row.getKey(), row.getValue());
        }
        return result;
    }

    private Map<String, BigDecimal> sumBy(String sql, UnaryOperator<String> keyMapper) {
        List<Map.Entry<String, BigDecimal>> rows = jdbc.query(
            sql,
            (resultSet, rowNumber) -> new AbstractMap.SimpleImmutableEntry<>(
                keyMapper.apply(resultSet.getString(1)), resultSet.getBigDecimal(2))
        );
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (Map.Entry<String, BigDecimal> row : rows) {
            result.put(row.getKey(), row.getValue());
        }
        return result;
    }

    private long count(String table) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        return value == null ? 0 : value;
    }
}
