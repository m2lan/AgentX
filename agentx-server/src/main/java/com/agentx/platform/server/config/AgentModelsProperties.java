package com.agentx.platform.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Server-side model registry configuration:
 * {@code agentx.agents.model-refs} selects the visible refs while
 * {@code agentx.agents.models.<ref>.*} supplies provider details. Provider
 * endpoints and API keys are never returned by console APIs.
 */
@ConfigurationProperties(prefix = "agentx.agents")
public class AgentModelsProperties {

    private List<String> modelRefs = new ArrayList<>(List.of("default"));
    private Map<String, ModelConfig> models = new LinkedHashMap<>();

    public List<String> getModelRefs() {
        return modelRefs;
    }

    public void setModelRefs(List<String> modelRefs) {
        this.modelRefs = modelRefs == null ? new ArrayList<>() : new ArrayList<>(modelRefs);
    }

    public Map<String, ModelConfig> getModels() {
        return models;
    }

    public void setModels(Map<String, ModelConfig> models) {
        this.models = models == null ? new LinkedHashMap<>() : new LinkedHashMap<>(models);
    }

    /**
     * Returns deduplicated refs in configured order, defaulting to {@code default}.
     */
    public List<String> normalizedModelRefs() {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (String raw : modelRefs) {
            if (raw == null) {
                continue;
            }
            for (String part : raw.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    values.add(trimmed);
                }
            }
        }
        if (values.isEmpty()) {
            values.add("default");
        }
        return List.copyOf(values);
    }

    public boolean hasExplicitModels() {
        return !models.isEmpty();
    }

    public static class ModelConfig {

        private String displayName;
        private String description;
        private String provider = "dashscope";
        private String model;
        private String baseUrl;
        private String apiKeyEnv;
        private String apiKey;
        private int maxIters = 4;
        private int maxRetries = 1;

        public String getDisplayName() {
            return displayName;
        }

        public void setDisplayName(String displayName) {
            this.displayName = displayName;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKeyEnv() {
            return apiKeyEnv;
        }

        public void setApiKeyEnv(String apiKeyEnv) {
            this.apiKeyEnv = apiKeyEnv;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public int getMaxIters() {
            return maxIters;
        }

        public void setMaxIters(int maxIters) {
            this.maxIters = maxIters;
        }

        public int getMaxRetries() {
            return maxRetries;
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
        }
    }
}
