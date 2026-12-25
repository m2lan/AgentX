package com.agentx.platform.core.pricing;

import java.util.Optional;

/**
 * Price lookup by the model name reported on {@code model.usage}. A missing
 * price means no cost estimate is produced.
 */
@FunctionalInterface
public interface ModelPricing {

    Optional<ModelPrice> priceFor(String modelName);

    static ModelPricing none() {
        return modelName -> Optional.empty();
    }
}
