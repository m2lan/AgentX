package com.agentx.platform.core.metrics;

import java.time.Instant;

/**
 * Read-only global aggregate over model.cost events in [from, to).
 */
public interface ModelCostSummaryStore {

    ModelCostSummary summarize(Instant from, Instant to);
}
