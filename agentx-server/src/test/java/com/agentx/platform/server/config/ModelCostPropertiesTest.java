package com.agentx.platform.server.config;

import com.agentx.platform.core.pricing.ModelCost;
import com.agentx.platform.core.pricing.ModelCostEstimator;
import com.agentx.platform.core.runtime.ModelUsage;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelCostPropertiesTest {

    @Test
    void bindsModelPricesAndBuildsACostEstimator() {
        ModelCostProperties properties = new Binder(new MapConfigurationPropertySource(Map.of(
            "agentx.cost.currency", "cny",
            "agentx.cost.models.qwen-plus.input-per-million-tokens", "0.8",
            "agentx.cost.models.qwen-plus.output-per-million-tokens", "2"
        ))).bind("agentx.cost", ModelCostProperties.class).get();

        ModelCostEstimator estimator = properties.toEstimator();
        ModelCost cost = estimator.estimate(new ModelUsage(
            "call_1", "qwen-plus", 1_000, 500, 0, 0, 0, 0, 1_500, 0.1)).orElseThrow();

        assertEquals("CNY", cost.currency());
        assertEquals(new BigDecimal("0.0008"), cost.inputCost().stripTrailingZeros());
        assertEquals(new BigDecimal("0.001"), cost.outputCost().stripTrailingZeros());
        assertEquals(new BigDecimal("0.0018"), cost.totalCost().stripTrailingZeros());
        assertTrue(estimator.estimate(new ModelUsage(
            "call_2", "another-model", 10, 5, 0, 0, 0, 0, 15, 0.1)).isEmpty());
    }

    @Test
    void invalidCurrenciesAndIncompletePricesFailStartup() {
        ModelCostProperties currency = new ModelCostProperties();
        currency.setCurrency("US");
        assertThrows(IllegalArgumentException.class, currency::toEstimator);

        ModelCostProperties missingOutput = new ModelCostProperties();
        ModelCostProperties.Price price = new ModelCostProperties.Price();
        price.setInputPerMillionTokens(new BigDecimal("0.8"));
        missingOutput.setModels(Map.of("qwen-plus", price));
        assertThrows(IllegalArgumentException.class, missingOutput::toEstimator);

        ModelCostProperties negative = new ModelCostProperties();
        ModelCostProperties.Price negativePrice = new ModelCostProperties.Price();
        negativePrice.setInputPerMillionTokens(new BigDecimal("-1"));
        negativePrice.setOutputPerMillionTokens(BigDecimal.ZERO);
        negative.setModels(Map.of("qwen-plus", negativePrice));
        assertThrows(IllegalArgumentException.class, negative::toEstimator);
    }
}
