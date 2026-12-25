package com.agentx.platform.server.config;

import com.agentx.platform.core.pricing.ModelCostEstimator;
import com.agentx.platform.core.pricing.ModelPrice;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Administrator price table used only to estimate model cost from provider
 * usage. Prices are per one million input/output tokens in a single currency;
 * no currency conversion, billing or provider invoice reconciliation is done.
 */
@ConfigurationProperties(prefix = "agentx.cost")
public class ModelCostProperties {

    private String currency = "USD";
    private Map<String, Price> models = new LinkedHashMap<>();

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public Map<String, Price> getModels() {
        return models;
    }

    public void setModels(Map<String, Price> models) {
        this.models = models == null ? new LinkedHashMap<>() : models;
    }

    public ModelCostEstimator toEstimator() {
        Map<String, ModelPrice> prices = new LinkedHashMap<>();
        for (Map.Entry<String, Price> entry : models.entrySet()) {
            String modelName = entry.getKey();
            Price price = entry.getValue();
            if (modelName == null || modelName.isBlank()) {
                throw new IllegalArgumentException("agentx.cost.models keys must not be blank");
            }
            if (price == null) {
                throw new IllegalArgumentException(
                    "agentx.cost.models['" + modelName + "'] must not be null");
            }
            try {
                prices.put(modelName, new ModelPrice(
                    modelName,
                    price.getInputPerMillionTokens(),
                    price.getOutputPerMillionTokens()
                ));
            } catch (RuntimeException invalid) {
                throw new IllegalArgumentException(
                    "Invalid price for agentx.cost.models['" + modelName + "']: "
                        + invalid.getMessage(), invalid);
            }
        }
        return new ModelCostEstimator(
            modelName -> Optional.ofNullable(prices.get(modelName)), currency);
    }

    public static class Price {

        private BigDecimal inputPerMillionTokens;
        private BigDecimal outputPerMillionTokens;

        public BigDecimal getInputPerMillionTokens() {
            return inputPerMillionTokens;
        }

        public void setInputPerMillionTokens(BigDecimal inputPerMillionTokens) {
            this.inputPerMillionTokens = inputPerMillionTokens;
        }

        public BigDecimal getOutputPerMillionTokens() {
            return outputPerMillionTokens;
        }

        public void setOutputPerMillionTokens(BigDecimal outputPerMillionTokens) {
            this.outputPerMillionTokens = outputPerMillionTokens;
        }
    }
}
