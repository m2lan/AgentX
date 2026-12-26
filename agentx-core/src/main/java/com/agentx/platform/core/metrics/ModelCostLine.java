package com.agentx.platform.core.metrics;

import java.math.BigDecimal;

/**
 * Aggregate model cost accounting for one (modelName, currency) pair.
 */
public record ModelCostLine(
    String modelName,
    String currency,
    long events,
    long inputTokens,
    long outputTokens,
    BigDecimal inputCost,
    BigDecimal outputCost,
    BigDecimal totalCost
) {
}
