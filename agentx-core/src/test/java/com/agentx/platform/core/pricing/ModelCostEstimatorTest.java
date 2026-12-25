package com.agentx.platform.core.pricing;

import com.agentx.platform.core.runtime.ModelUsage;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelCostEstimatorTest {

    private static final ModelUsage USAGE = new ModelUsage(
        "call_1", "qwen-test", 1_000, 500, 100, 0, 0, 0, 1_600, 0.25);

    @Test
    void estimatesInputAndOutputCostAtFixedTwelveDecimalScale() {
        ModelCostEstimator estimator = estimator("USD", "0.8", "2.0");

        ModelCost cost = estimator.estimate(USAGE).orElseThrow();

        assertEquals("call_1", cost.modelCallId());
        assertEquals("qwen-test", cost.modelName());
        assertEquals("USD", cost.currency());
        assertEquals(new BigDecimal("0.8"), cost.inputPerMillionTokens());
        assertEquals(new BigDecimal("2.0"), cost.outputPerMillionTokens());
        assertEquals(1_000, cost.inputTokens());
        assertEquals(500, cost.outputTokens());
        assertEquals(new BigDecimal("0.000800000000"), cost.inputCost());
        assertEquals(new BigDecimal("0.001000000000"), cost.outputCost());
        assertEquals(new BigDecimal("0.001800000000"), cost.totalCost());
        assertEquals(ModelCostEstimator.COST_SCALE, cost.totalCost().scale());

        var data = cost.toEventData();
        assertEquals("call_1", data.get("modelCallId"));
        assertEquals("qwen-test", data.get("modelName"));
        assertEquals("USD", data.get("currency"));
        assertTrue(data.containsKey("inputCost"));
        assertTrue(data.containsKey("outputCost"));
        assertTrue(data.containsKey("totalCost"));
        assertFalse(data.toString().contains("prompt"));
        assertThrows(UnsupportedOperationException.class, () -> data.put("x", "y"));
    }

    @Test
    void smallAndZeroTokenCallsStillKeepTheConfiguredScale() {
        ModelCostEstimator estimator = estimator("USD", "0.8", "2");

        ModelCost oneToken = estimator.estimate(new ModelUsage(
            "call_2", "qwen-test", 1, 0, 0, 0, 0, 0, 1, 0.1)).orElseThrow();
        ModelCost zero = estimator.estimate(new ModelUsage(
            "call_3", "qwen-test", 0, 0, 0, 0, 0, 0, 0, 0.1)).orElseThrow();

        assertEquals(new BigDecimal("0.000000800000"), oneToken.inputCost());
        assertEquals(new BigDecimal("0.000000000000"), zero.inputCost());
        assertEquals(new BigDecimal("0.000000000000"), zero.totalCost());
        assertEquals(ModelCostEstimator.COST_SCALE, zero.totalCost().scale());
    }

    @Test
    void unknownModelOrZeroPriceNeverInventsACost() {
        ModelCostEstimator knownOnly = estimator("usd", "0.8", "2");
        assertTrue(knownOnly.estimate(new ModelUsage(
            "call_4", "other-model", 10, 10, 0, 0, 0, 0, 20, 0.1)).isEmpty());
        assertTrue(knownOnly.estimate(null).isEmpty());
        assertEquals("USD", knownOnly.currency());

        ModelCostEstimator zeroPriced = estimator("USD", "0", "0");
        assertEquals(BigDecimal.ZERO.compareTo(
            zeroPriced.estimate(USAGE).orElseThrow().totalCost()), 0);
    }

    @Test
    void invalidPricesAndCurrenciesFailOpenlyAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new ModelPrice(
            "qwen-test", new BigDecimal("-0.1"), BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new ModelPrice(
            " ", BigDecimal.ONE, BigDecimal.ONE));
        assertThrows(NullPointerException.class, () -> new ModelPrice(
            "qwen-test", null, BigDecimal.ONE));
        assertThrows(IllegalArgumentException.class, () -> new ModelCostEstimator(
            model -> Optional.empty(), "US"));
        assertThrows(IllegalArgumentException.class, () -> new ModelCostEstimator(
            model -> Optional.empty(), " "));
        assertTrue(new ModelCostEstimator(ModelPricing.none(), "USD")
            .estimate(USAGE).isEmpty());
    }

    private static ModelCostEstimator estimator(
        String currency,
        String inputPerMillion,
        String outputPerMillion
    ) {
        ModelPrice price = new ModelPrice(
            "qwen-test", new BigDecimal(inputPerMillion), new BigDecimal(outputPerMillion));
        return new ModelCostEstimator(
            modelName -> "qwen-test".equals(modelName)
                ? Optional.of(price)
                : Optional.empty(),
            currency
        );
    }
}
