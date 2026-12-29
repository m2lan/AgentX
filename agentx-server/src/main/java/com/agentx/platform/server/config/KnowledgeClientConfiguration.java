package com.agentx.platform.server.config;

import com.agentx.platform.core.model.ContractEmbeddingClient;
import com.agentx.platform.core.model.ContractReranker;
import com.agentx.platform.core.model.EmbeddingClient;
import com.agentx.platform.core.model.Reranker;
import com.agentx.platform.knowledge.DashScopeEmbeddingClient;
import com.agentx.platform.knowledge.DashScopeReranker;
import com.agentx.platform.knowledge.OpenAiCompatibleEmbeddingClient;
import com.agentx.platform.knowledge.OpenAiCompatibleReranker;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.time.Duration;
import java.util.Locale;

/**
 * Builds embedding and optional rerank clients from server configuration.
 * Unknown providers, missing credentials and empty remote base URLs fail
 * during startup rather than on the first retrieval request.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KnowledgeProperties.class)
@ConditionalOnProperty(prefix = "agentx.knowledge", name = "enabled", havingValue = "true")
public class KnowledgeClientConfiguration {

    @Bean
    EmbeddingClient knowledgeEmbeddingClient(
        KnowledgeProperties properties,
        Environment environment
    ) {
        KnowledgeProperties.Embedding config = properties.getEmbedding();
        String provider = normalizedProvider(config.getProvider(), "embedding");
        if ("contract".equals(provider)) {
            int dimensions = config.getDimensions();
            if (dimensions < 8 || dimensions > 4096) {
                throw new IllegalStateException(
                    "agentx.knowledge.embedding.dimensions must be between 8 and 4096");
            }
            return new ContractEmbeddingClient(dimensions);
        }
        String model = requiredText(
            config.getModel(), "agentx.knowledge.embedding.model");
        String baseUrl = requiredText(
            config.getBaseUrl(), "agentx.knowledge.embedding.base-url");
        String apiKey = resolveApiKey(
            "embedding", config.getApiKey(), config.getApiKeyEnv(), environment);
        Duration timeout = timeout(config.getTimeoutMs(), "agentx.knowledge.embedding.timeout-ms");
        return switch (provider) {
            case "openai-compatible" -> new OpenAiCompatibleEmbeddingClient(
                baseUrl, apiKey, model, config.getDimensions(), timeout);
            case "dashscope" -> new DashScopeEmbeddingClient(
                baseUrl, apiKey, model, config.getDimensions(), timeout);
            default -> throw new IllegalStateException(
                "Unsupported embedding provider: " + provider);
        };
    }

    @Bean
    @ConditionalOnProperty(
        prefix = "agentx.knowledge.rerank",
        name = "enabled",
        havingValue = "true"
    )
    Reranker knowledgeReranker(
        KnowledgeProperties properties,
        Environment environment,
        EmbeddingClient embeddingClient
    ) {
        KnowledgeProperties.Rerank config = properties.getRerank();
        String provider = normalizedProvider(config.getProvider(), "rerank");
        if ("contract".equals(provider)) {
            return new ContractReranker(embeddingClient);
        }
        String model = requiredText(
            config.getModel(), "agentx.knowledge.rerank.model");
        String baseUrl = requiredText(
            config.getBaseUrl(), "agentx.knowledge.rerank.base-url");
        String apiKey = resolveApiKey(
            "rerank", config.getApiKey(), config.getApiKeyEnv(), environment);
        Duration timeout = timeout(config.getTimeoutMs(), "agentx.knowledge.rerank.timeout-ms");
        return switch (provider) {
            case "openai-compatible" -> new OpenAiCompatibleReranker(
                baseUrl, apiKey, model, timeout);
            case "dashscope" -> new DashScopeReranker(baseUrl, apiKey, model, timeout);
            default -> throw new IllegalStateException(
                "Unsupported rerank provider: " + provider);
        };
    }

    private static String normalizedProvider(String raw, String purpose) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException(
                "agentx.knowledge." + purpose + ".provider is required");
        }
        String provider = raw.strip().toLowerCase(Locale.ROOT);
        if (!provider.equals("contract")
            && !provider.equals("dashscope")
            && !provider.equals("openai-compatible")) {
            throw new IllegalStateException(
                "Unsupported " + purpose + " provider: " + provider);
        }
        return provider;
    }

    private static String requiredText(String value, String property) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(property + " is required");
        }
        return value.strip();
    }

    private static String resolveApiKey(
        String purpose,
        String direct,
        String envName,
        Environment environment
    ) {
        if (direct != null && !direct.isBlank()) {
            return direct;
        }
        if (envName == null || envName.isBlank()) {
            throw new IllegalStateException(
                "Missing API key for " + purpose + " provider (set api-key-env)");
        }
        String value = environment.getProperty(envName);
        if (value == null || value.isBlank()) {
            value = System.getenv(envName);
        }
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                "Missing API key for " + purpose + " provider (environment variable "
                    + envName + " is not set)");
        }
        return value;
    }

    private static Duration timeout(long timeoutMs, String property) {
        if (timeoutMs <= 0) {
            throw new IllegalStateException(property + " must be positive");
        }
        return Duration.ofMillis(timeoutMs);
    }
}
