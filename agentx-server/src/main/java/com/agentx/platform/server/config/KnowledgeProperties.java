package com.agentx.platform.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Server-only knowledge configuration. Provider endpoints, API keys and raw
 * model credentials never appear in console APIs or knowledge tables.
 */
@ConfigurationProperties(prefix = "agentx.knowledge")
public class KnowledgeProperties {

    private boolean enabled;
    private final Embedding embedding = new Embedding();
    private final Rerank rerank = new Rerank();
    private final Ingestion ingestion = new Ingestion();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Embedding getEmbedding() {
        return embedding;
    }

    public Rerank getRerank() {
        return rerank;
    }

    public Ingestion getIngestion() {
        return ingestion;
    }

    public static class Embedding {

        private String provider = "contract";
        private String model = "contract-embedding";
        private String baseUrl;
        private String apiKeyEnv;
        private String apiKey;
        private int dimensions = 128;
        private long timeoutMs = 30000;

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

        public int getDimensions() {
            return dimensions;
        }

        public void setDimensions(int dimensions) {
            this.dimensions = dimensions;
        }

        public long getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(long timeoutMs) {
            this.timeoutMs = timeoutMs;
        }
    }

    public static class Rerank {

        private boolean enabled;
        private String provider = "contract";
        private String model = "contract-rerank";
        private String baseUrl;
        private String apiKeyEnv;
        private String apiKey;
        private long timeoutMs = 30000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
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

        public long getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(long timeoutMs) {
            this.timeoutMs = timeoutMs;
        }
    }

    public static class Ingestion {

        private boolean enabled = true;
        private int batchSize = 4;
        private long pollIntervalMs = 500;
        private long leaseTtlMs = 60000;
        private int maxFileBytes = 10 * 1024 * 1024;
        private int maxPages = 500;
        private int maxLines = 100_000;
        private int maxChunks = 2_000;
        private int maxZipRatioPercent = 100;
        private long maxZipUncompressedBytes = 100L * 1024 * 1024;
        private int maxTextChars = 5_000_000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public long getPollIntervalMs() {
            return pollIntervalMs;
        }

        public void setPollIntervalMs(long pollIntervalMs) {
            this.pollIntervalMs = pollIntervalMs;
        }

        public long getLeaseTtlMs() {
            return leaseTtlMs;
        }

        public void setLeaseTtlMs(long leaseTtlMs) {
            this.leaseTtlMs = leaseTtlMs;
        }

        public int getMaxFileBytes() {
            return maxFileBytes;
        }

        public void setMaxFileBytes(int maxFileBytes) {
            this.maxFileBytes = maxFileBytes;
        }

        public int getMaxPages() {
            return maxPages;
        }

        public void setMaxPages(int maxPages) {
            this.maxPages = maxPages;
        }

        public int getMaxLines() {
            return maxLines;
        }

        public void setMaxLines(int maxLines) {
            this.maxLines = maxLines;
        }

        public int getMaxChunks() {
            return maxChunks;
        }

        public void setMaxChunks(int maxChunks) {
            this.maxChunks = maxChunks;
        }

        public int getMaxZipRatioPercent() {
            return maxZipRatioPercent;
        }

        public void setMaxZipRatioPercent(int maxZipRatioPercent) {
            this.maxZipRatioPercent = maxZipRatioPercent;
        }

        public long getMaxZipUncompressedBytes() {
            return maxZipUncompressedBytes;
        }

        public void setMaxZipUncompressedBytes(long maxZipUncompressedBytes) {
            this.maxZipUncompressedBytes = maxZipUncompressedBytes;
        }

        public int getMaxTextChars() {
            return maxTextChars;
        }

        public void setMaxTextChars(int maxTextChars) {
            this.maxTextChars = maxTextChars;
        }
    }
}
