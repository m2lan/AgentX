package com.agentx.platform.protocol;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ModelCostReportView(
    Instant from,
    Instant to,
    long events,
    List<ModelCostLineView> models,
    Map<String, BigDecimal> totalByCurrency
) {
    public ModelCostReportView {
        models = List.copyOf(models);
        totalByCurrency = Map.copyOf(totalByCurrency);
    }
}
