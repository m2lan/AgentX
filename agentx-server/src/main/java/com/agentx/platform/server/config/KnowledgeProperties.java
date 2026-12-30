package com.agentx.platform.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;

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
    private final Index index = new Index();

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

    public Index getIndex() {
        return index;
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

    /**
     * Retrieval index selection and pgvector tuning. Default {@code jdbc}
     * preserves the historical cross-dialect candidate scan; {@code pgvector}
     * requires PostgreSQL with the vector extension and fails startup when
     * unavailable.
     */
    public static class Index {

        private String mode = "jdbc";
        private int dimensions = 0;
        private int hnswM = 16;
        private int hnswEfConstruction = 64;
        private int efSearch = 100;
        private boolean iterativeScan = true;
        private int maxScanTuples = 20_000;
        private boolean exactFallback = true;

        public String getMode() {
            return mode;
        }

        public void setMode(String mode) {
            String normalized = mode == null ? null : mode.strip().toLowerCase(Locale.ROOT);
            if (!"jdbc".equals(normalized) && !"pgvector".equals(normalized)) {
                throw new IllegalArgumentException(
                    "agentx.knowledge.index.mode must be jdbc or pgvector");
            }
            this.mode = normalized;
        }

        public int getDimensions() {
            return dimensions;
        }

        public void setDimensions(int dimensions) {
            if (dimensions < 0 || dimensions > 4096) {
                throw new IllegalArgumentException(
                    "agentx.knowledge.index.dimensions must be between 0 and 4096");
            }
            this.dimensions = dimensions;
        }

        public int getHnswM() {
            return hnswM;
        }

        public void setHnswM(int hnswM) {
            if (hnswM < 2 || hnswM > 100) {
                throw new IllegalArgumentException(
                    "agentx.knowledge.index.hnsw-m must be between 2 and 100");
            }
            this.hnswM = hnswM;
        }

        public int getHnswEfConstruction() {
            return hnswEfConstruction;
        }

        public void setHnswEfConstruction(int hnswEfConstruction) {
            if (hnswEfConstruction < 4 || hnswEfConstruction > 1000) {
                throw new IllegalArgumentException(
                    "agentx.knowledge.index.hnsw-ef-construction must be between 4 and 1000");
            }
            this.hnswEfConstruction = hnswEfConstruction;
        }

        public int getEfSearch() {
            return efSearch;
        }

        public void setEfSearch(int efSearch) {
            if (efSearch < 1 || efSearch > 1000) {
                throw new IllegalArgumentException(
                    "agentx.knowledge.index.ef-search must be between 1 and 1000");
            }
            this.efSearch = efSearch;
        }

        public boolean isIterativeScan() {
            return iterativeScan;
        }

        public void setIterativeScan(boolean iterativeScan) {
            this.iterativeScan = iterativeScan;
        }

        public int getMaxScanTuples() {
            return maxScanTuples;
        }

        public void setMaxScanTuples(int maxScanTuples) {
            if (maxScanTuples < 1) {
                throw new IllegalArgumentException(
                    "agentx.knowledge.index.max-scan-tuples must be positive");
            }
            this.maxScanTuples = maxScanTuples;
        }

        public boolean isExactFallback() {
            return exactFallback;
        }

        public void setExactFallback(boolean exactFallback) {
            this.exactFallback = exactFallback;
        }
    }
}
