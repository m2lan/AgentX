package com.agentx.platform.core.pricing;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Estimated cost for one provider usage report. Contains only accounting
 * metadata and configured unit prices, never prompts, tool data or responses.
 */
public record ModelCost(
    String modelCallId,
    String modelName,
    String currency,
    BigDecimal inputPerMillionTokens,
    BigDecimal outputPerMillionTokens,
    long inputTokens,
    long outputTokens,
    BigDecimal inputCost,
    BigDecimal outputCost,
    BigDecimal totalCost
) {

    public ModelCost {
        Objects.requireNonNull(modelCallId, "modelCallId");
        Objects.requireNonNull(modelName, "modelName");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(inputPerMillionTokens, "inputPerMillionTokens");
        Objects.requireNonNull(outputPerMillionTokens, "outputPerMillionTokens");
        Objects.requireNonNull(inputCost, "inputCost");
        Objects.requireNonNull(outputCost, "outputCost");
        Objects.requireNonNull(totalCost, "totalCost");
        if (inputTokens < 0 || outputTokens < 0) {
            throw new IllegalArgumentException("Token counts must not be negative");
        }
    }

    public Map<String, Object> toEventData() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("modelCallId", modelCallId);
        data.put("modelName", modelName);
        data.put("currency", currency);
        data.put("inputPerMillionTokens", inputPerMillionTokens);
        data.put("outputPerMillionTokens", outputPerMillionTokens);
        data.put("inputTokens", inputTokens);
        data.put("outputTokens", outputTokens);
        data.put("inputCost", inputCost);
        data.put("outputCost", outputCost);
        data.put("totalCost", totalCost);
        return Collections.unmodifiableMap(data);
    }
}
