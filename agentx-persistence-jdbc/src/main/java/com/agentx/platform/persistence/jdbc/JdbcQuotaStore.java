package com.agentx.platform.persistence.jdbc;

import com.agentx.platform.core.quota.QuotaScope;
import com.agentx.platform.core.quota.QuotaStore;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Cross-instance fixed-window quota counters. Increments use a conditional
 * UPDATE on the primary-key row, falling back to an INSERT when the window is
 * first created and retrying the UPDATE if another instance inserted
 * concurrently. No dialect-specific upsert or row-lock hint is required.
 */
public final class JdbcQuotaStore implements QuotaStore {

    private static final String RUN_START = "run-start";
    private static final String TOKENS = "tokens";

    private final JdbcTemplate jdbc;

    public JdbcQuotaStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public boolean tryConsumeRunStart(QuotaScope scope, long windowStart, long max) {
        Objects.requireNonNull(scope, "scope");
        if (max <= 0) {
            return false;
        }
        if (incrementRunStart(scope, windowStart, max) == 1) {
            return true;
        }
        try {
            jdbc.update(
                """
                    INSERT INTO agentx_quota_window
                        (tenant_id, workspace_id, agent_id, external_user_id,
                         kind, window_start, used_count)
                    VALUES (?, ?, ?, ?, ?, ?, 1)
                    """,
                scope.tenantId(),
                scope.workspaceId(),
                scope.agentId(),
                scope.externalUserId(),
                RUN_START,
                windowStart
            );
            return true;
        } catch (DataIntegrityViolationException concurrentInsert) {
            return incrementRunStart(scope, windowStart, max) == 1;
        }
    }

    @Override
    public long runStartsUsed(QuotaScope scope, long windowStart) {
        return usedCount(scope, RUN_START, windowStart);
    }

    @Override
    public long tokensUsed(QuotaScope scope, long windowStart) {
        return usedCount(scope, TOKENS, windowStart);
    }

    private long usedCount(QuotaScope scope, String kind, long windowStart) {
        Objects.requireNonNull(scope, "scope");
        List<Long> rows = jdbc.query(
            """
                SELECT used_count
                FROM agentx_quota_window
                WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ?
                  AND external_user_id = ? AND kind = ? AND window_start = ?
                """,
            (resultSet, rowNumber) -> resultSet.getLong(1),
            scope.tenantId(),
            scope.workspaceId(),
            scope.agentId(),
            scope.externalUserId(),
            kind,
            windowStart
        );
        return rows.isEmpty() ? 0 : rows.get(0);
    }

    @Override
    public long addTokens(QuotaScope scope, long windowStart, long tokens) {
        Objects.requireNonNull(scope, "scope");
        if (tokens < 0) {
            throw new IllegalArgumentException("tokens must not be negative");
        }
        if (tokens == 0) {
            return tokensUsed(scope, windowStart);
        }
        if (incrementTokens(scope, windowStart, tokens) == 1) {
            return tokensUsed(scope, windowStart);
        }
        try {
            jdbc.update(
                """
                    INSERT INTO agentx_quota_window
                        (tenant_id, workspace_id, agent_id, external_user_id,
                         kind, window_start, used_count)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                scope.tenantId(),
                scope.workspaceId(),
                scope.agentId(),
                scope.externalUserId(),
                TOKENS,
                windowStart,
                tokens
            );
            return tokens;
        } catch (DataIntegrityViolationException concurrentInsert) {
            if (incrementTokens(scope, windowStart, tokens) != 1) {
                throw concurrentInsert;
            }
            return tokensUsed(scope, windowStart);
        }
    }

    @Override
    public BigDecimal costUsed(QuotaScope scope, long windowStart, String currency) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(currency, "currency");
        List<BigDecimal> rows = jdbc.query(
            """
                SELECT used_cost
                FROM agentx_cost_window
                WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ?
                  AND external_user_id = ? AND currency = ? AND window_start = ?
                """,
            (resultSet, rowNumber) -> resultSet.getBigDecimal(1),
            scope.tenantId(),
            scope.workspaceId(),
            scope.agentId(),
            scope.externalUserId(),
            currency,
            windowStart
        );
        return rows.isEmpty() ? BigDecimal.ZERO : rows.get(0);
    }

    @Override
    public BigDecimal addCost(
        QuotaScope scope,
        long windowStart,
        String currency,
        BigDecimal cost
    ) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(currency, "currency");
        if (cost == null || cost.signum() < 0) {
            throw new IllegalArgumentException("cost must not be negative");
        }
        if (cost.signum() == 0) {
            return costUsed(scope, windowStart, currency);
        }
        if (incrementCost(scope, windowStart, currency, cost) == 1) {
            return costUsed(scope, windowStart, currency);
        }
        try {
            jdbc.update(
                """
                    INSERT INTO agentx_cost_window
                        (tenant_id, workspace_id, agent_id, external_user_id,
                         currency, window_start, used_cost)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                scope.tenantId(),
                scope.workspaceId(),
                scope.agentId(),
                scope.externalUserId(),
                currency,
                windowStart,
                cost
            );
            return cost;
        } catch (DataIntegrityViolationException concurrentInsert) {
            if (incrementCost(scope, windowStart, currency, cost) != 1) {
                throw concurrentInsert;
            }
            return costUsed(scope, windowStart, currency);
        }
    }

    private int incrementCost(
        QuotaScope scope,
        long windowStart,
        String currency,
        BigDecimal cost
    ) {
        return jdbc.update(
            """
                UPDATE agentx_cost_window
                SET used_cost = used_cost + ?
                WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ?
                  AND external_user_id = ? AND currency = ? AND window_start = ?
                """,
            cost,
            scope.tenantId(),
            scope.workspaceId(),
            scope.agentId(),
            scope.externalUserId(),
            currency,
            windowStart
        );
    }

    private int incrementRunStart(QuotaScope scope, long windowStart, long max) {
        return jdbc.update(
            """
                UPDATE agentx_quota_window
                SET used_count = used_count + 1
                WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ?
                  AND external_user_id = ? AND kind = ? AND window_start = ?
                  AND used_count < ?
                """,
            scope.tenantId(),
            scope.workspaceId(),
            scope.agentId(),
            scope.externalUserId(),
            RUN_START,
            windowStart,
            max
        );
    }

    private int incrementTokens(QuotaScope scope, long windowStart, long tokens) {
        return jdbc.update(
            """
                UPDATE agentx_quota_window
                SET used_count = used_count + ?
                WHERE tenant_id = ? AND workspace_id = ? AND agent_id = ?
                  AND external_user_id = ? AND kind = ? AND window_start = ?
                """,
            tokens,
            scope.tenantId(),
            scope.workspaceId(),
            scope.agentId(),
            scope.externalUserId(),
            TOKENS,
            windowStart
        );
    }
}
