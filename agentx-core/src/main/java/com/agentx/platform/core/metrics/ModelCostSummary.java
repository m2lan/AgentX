package com.agentx.platform.core.metrics;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Bounded window aggregate over recorded model.cost events. No user, run,
 * prompt or event-content fields are exposed.
 */
public record ModelCostSummary(
    boolean truncated,
    long events,
    List<ModelCostLine> models,
    Map<String, BigDecimal> totalByCurrency
) {
    public ModelCostSummary {
        models = List.copyOf(models);
        totalByCurrency = Map.copyOf(totalByCurrency);
    }
}
