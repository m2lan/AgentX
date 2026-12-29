package com.agentx.platform.core.metrics;

import java.time.Instant;

/**
 * Read-only global aggregate over model.cost events in [from, to).
 */
public interface ModelCostSummaryStore {

    ModelCostSummary summarize(Instant from, Instant to);

    /**
     * Scoped window aggregate used by the console operations overview.
     * Implementations that can attribute cost events to a run should restrict
     * the result to the given tenant/workspace; the default keeps legacy
     * global aggregators working for non-console callers.
     */
    default ModelCostSummary summarize(
        String tenantId,
        String workspaceId,
        Instant from,
        Instant to
    ) {
        return summarize(from, to);
    }
}
