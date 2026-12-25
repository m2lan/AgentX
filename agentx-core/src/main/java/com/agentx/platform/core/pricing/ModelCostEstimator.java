package com.agentx.platform.core.pricing;

import com.agentx.platform.core.runtime.ModelUsage;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Estimates per-call model cost from administrator-configured token prices
 * and the provider-reported input/output token counts.
 *
 * <p>Only input and output tokens are priced; cached, cache-creation,
 * reasoning and tool-use-prompt counters are not separately discounted or
 * added. The result is an estimate for visibility, not an invoice, and the
 * platform never converts currencies. Cost is computed only after a
 * {@code model.usage} event has been accepted.</p>
 */
public final class ModelCostEstimator {

    public static final int COST_SCALE = 12;

    private static final BigDecimal ONE_MILLION = BigDecimal.valueOf(1_000_000);
    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");

    private final ModelPricing pricing;
    private final String currency;

    public ModelCostEstimator(ModelPricing pricing, String currency) {
        this.pricing = Objects.requireNonNull(pricing, "pricing");
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("Cost currency must not be blank");
        }
        String normalized = currency.trim().toUpperCase(Locale.ROOT);
        if (!CURRENCY.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Cost currency must be a 3-letter code");
        }
        this.currency = normalized;
    }

    public String currency() {
        return currency;
    }

    /**
     * Returns an estimate only when the reported model has a configured price.
     */
    public Optional<ModelCost> estimate(ModelUsage usage) {
        if (usage == null) {
            return Optional.empty();
        }
        Optional<ModelPrice> found = pricing.priceFor(usage.modelName());
        if (found == null || found.isEmpty()) {
            return Optional.empty();
        }
        ModelPrice price = found.get();
        BigDecimal inputCost = cost(price.inputPerMillionTokens(), usage.inputTokens());
        BigDecimal outputCost = cost(price.outputPerMillionTokens(), usage.outputTokens());
        return Optional.of(new ModelCost(
            usage.modelCallId(),
            usage.modelName(),
            currency,
            price.inputPerMillionTokens(),
            price.outputPerMillionTokens(),
            usage.inputTokens(),
            usage.outputTokens(),
            inputCost,
            outputCost,
            inputCost.add(outputCost)
        ));
    }

    private static BigDecimal cost(BigDecimal pricePerMillion, long tokens) {
        if (tokens == 0) {
            return BigDecimal.ZERO.setScale(COST_SCALE, RoundingMode.UNNECESSARY);
        }
        return pricePerMillion.multiply(BigDecimal.valueOf(tokens))
            .divide(ONE_MILLION, COST_SCALE, RoundingMode.HALF_UP);
    }
}
