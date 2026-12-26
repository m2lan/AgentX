package com.agentx.platform.protocol;

import java.math.BigDecimal;

public record ModelCostLineView(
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
