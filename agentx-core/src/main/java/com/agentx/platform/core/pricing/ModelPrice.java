package com.agentx.platform.core.pricing;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Administrator-configured per-million-token prices for one model name. These
 * are estimates only and never provider-reported billing amounts.
 */
public record ModelPrice(
    String modelName,
    BigDecimal inputPerMillionTokens,
    BigDecimal outputPerMillionTokens
) {

    public ModelPrice {
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("modelName must not be blank");
        }
        Objects.requireNonNull(inputPerMillionTokens, "inputPerMillionTokens");
        Objects.requireNonNull(outputPerMillionTokens, "outputPerMillionTokens");
        if (inputPerMillionTokens.signum() < 0 || outputPerMillionTokens.signum() < 0) {
            throw new IllegalArgumentException("Model prices must not be negative");
        }
    }
}
