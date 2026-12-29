package com.agentx.platform.server.config;

import com.agentx.platform.core.approval.ApprovalSuspensionService;
import com.agentx.platform.core.approval.ToolApprovalGate;
import com.agentx.platform.core.execution.WriteExecutionLedger;
import com.agentx.platform.core.policy.ConnectorAccessPolicy;
import com.agentx.platform.core.policy.PolicyEnforcedReadOnlyToolProvider;
import com.agentx.platform.core.policy.PolicyEnforcedWriteToolProvider;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.tool.ManagedAgentReadOnlyTools;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.WriteToolProvider;
import com.agentx.platform.runtime.agentscope.AgentScopeRuntime;
import com.agentx.platform.runtime.agentscope.ModelRegistry;
import com.agentx.platform.runtime.agentscope.OpenAiCompatibleChatModel;
import com.agentx.platform.knowledge.search.KnowledgeSearchToolProvider;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.dashscope.DashScopeChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Provider configuration is an outer-layer concern. AgentScope itself never
 * sees Spring or platform tenant types.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "agentx.runtime", havingValue = "agentscope")
public class AgentScopeRuntimeConfiguration {

    @Bean
    AgentRuntime agentScopeAgentRuntime(
        List<ReadOnlyToolProvider> toolProviders,
        List<WriteToolProvider> writeToolProviders,
        ToolApprovalGate approvalGate,
        WriteExecutionLedger executionLedger,
        ApprovalSuspensionService suspensionService,
        ConnectorAccessPolicy accessPolicy,
        ObjectProvider<KnowledgeSearchToolProvider> knowledgeToolProvider,
        AgentModelsProperties modelProperties,
        Environment environment,
        @Value("${agentx.agentscope.api-key:}") String legacyApiKey,
        @Value("${agentx.agentscope.model:qwen-plus}") String legacyModelName,
        @Value("${agentx.agentscope.base-url:}") String legacyBaseUrl,
        @Value("${agentx.agentscope.system-prompt}") String systemPrompt,
        @Value("${agentx.agentscope.max-iters:4}") int legacyMaxIters,
        @Value("${agentx.agentscope.max-retries:1}") int legacyMaxRetries,
        @Value("${agentx.approval.durable-resume:false}") boolean durableResume
    ) {
        ModelRegistry registry = buildModelRegistry(
            modelProperties, environment, legacyApiKey, legacyModelName, legacyBaseUrl,
            legacyMaxIters, legacyMaxRetries);
        ReadOnlyToolProvider runtimeTools = assembleRuntimeTools(
            toolProviders, knowledgeToolProvider.getIfAvailable(), accessPolicy);
        return createRuntime(
            runtimeTools,
            PolicyEnforcedWriteToolProvider.enforce(
                combineWriteTools(writeToolProviders), accessPolicy),
            approvalGate, executionLedger, durableResume, suspensionService,
            registry, systemPrompt);
    }

    static ReadOnlyToolProvider assembleRuntimeTools(
        List<ReadOnlyToolProvider> toolProviders,
        KnowledgeSearchToolProvider knowledge,
        ConnectorAccessPolicy accessPolicy
    ) {
        List<ReadOnlyToolProvider> hostProviders = toolProviders == null
            ? List.of()
            : toolProviders.stream()
                .filter(provider -> !(provider instanceof KnowledgeSearchToolProvider))
                .toList();
        ReadOnlyToolProvider hostTools = ManagedAgentReadOnlyTools.enforce(
            PolicyEnforcedReadOnlyToolProvider.enforce(
                combineTools(hostProviders), accessPolicy));
        return knowledge == null ? hostTools
            : combineTools(List.of(
                hostTools,
                PolicyEnforcedReadOnlyToolProvider.enforce(knowledge, accessPolicy)));
    }

    /**
     * Builds and validates every declared model reference. Missing API keys,
     * unsupported providers, missing refs and refs not declared in
     * {@code model-refs} all fail startup rather than falling back silently.
     */
    static ModelRegistry buildModelRegistry(
        AgentModelsProperties properties,
        Environment environment,
        String legacyApiKey,
        String legacyModelName,
        String legacyBaseUrl,
        int legacyMaxIters,
        int legacyMaxRetries
    ) {
        List<String> refs = properties.normalizedModelRefs();
        Set<String> configured = new LinkedHashSet<>(properties.getModels().keySet());
        for (String key : configured) {
            if (!refs.contains(key)) {
                throw new IllegalStateException(
                    "agentx.agents.models." + key
                        + " is not declared in agentx.agents.model-refs");
            }
        }
        Map<String, ModelRegistry.Registration> registrations = new LinkedHashMap<>();
        for (String ref : refs) {
            AgentModelsProperties.ModelConfig config = properties.getModels().get(ref);
            boolean useLegacy = config == null && ref.equals(ModelRegistry.DEFAULT_REF);
            if (config == null && !useLegacy) {
                throw new IllegalStateException(
                    "agentx.agents.models." + ref
                        + " is missing from the configured model registry");
            }
            String provider = config == null || config.getProvider() == null
                || config.getProvider().isBlank()
                ? "dashscope" : config.getProvider().strip();
            if (!"dashscope".equalsIgnoreCase(provider)
                && !OpenAiCompatibleChatModel.PROVIDER.equalsIgnoreCase(provider)) {
                throw new IllegalStateException(
                    "Unsupported model provider for modelRef " + ref + ": " + provider);
            }
            String modelName = config == null || config.getModel() == null
                || config.getModel().isBlank()
                ? (useLegacy ? legacyModelName : null)
                : config.getModel().strip();
            if (modelName == null || modelName.isBlank()) {
                throw new IllegalStateException(
                    "agentx.agents.models." + ref + ".model is required");
            }
            String baseUrl = config == null
                ? legacyBaseUrl
                : (config.getBaseUrl() == null ? legacyBaseUrl : config.getBaseUrl());
            if (OpenAiCompatibleChatModel.PROVIDER.equalsIgnoreCase(provider)
                && (baseUrl == null || baseUrl.isBlank())) {
                throw new IllegalStateException(
                    "agentx.agents.models." + ref
                        + ".base-url is required for provider openai-compatible");
            }
            String apiKey = resolveApiKey(
                ref, config, environment, useLegacy ? legacyApiKey : null);
            int maxIters = config == null ? legacyMaxIters : config.getMaxIters();
            int maxRetries = config == null ? legacyMaxRetries : config.getMaxRetries();
            Model model = buildModel(provider, apiKey, modelName, baseUrl);
            registrations.put(ref, new ModelRegistry.Registration(
                ref, model, maxIters, maxRetries));
        }
        return new ModelRegistry(registrations);
    }

    private static String resolveApiKey(
        String ref,
        AgentModelsProperties.ModelConfig config,
        Environment environment,
        String legacyFallback
    ) {
        String direct = config == null ? null : config.getApiKey();
        if (direct != null && !direct.isBlank()) {
            return direct;
        }
        String envName = config == null ? null : config.getApiKeyEnv();
        if (envName != null && !envName.isBlank()) {
            String value = environment.getProperty(envName);
            if (value == null || value.isBlank()) {
                value = System.getenv(envName);
            }
            if (value == null || value.isBlank()) {
                throw new IllegalStateException(
                    "Missing API key for modelRef " + ref
                        + " (environment variable " + envName + " is not set)");
            }
            return value;
        }
        if (legacyFallback != null && !legacyFallback.isBlank()) {
            return legacyFallback;
        }
        throw new IllegalStateException(
            "Missing API key for modelRef " + ref + " (set api-key-env)");
    }

    static ReadOnlyToolProvider combineTools(List<ReadOnlyToolProvider> providers) {
        if (providers == null || providers.isEmpty()) {
            return ReadOnlyToolProvider.none();
        }
        if (providers.size() == 1) {
            return providers.get(0);
        }
        return request -> providers.stream()
            .flatMap(provider -> provider.toolsFor(request).stream())
            .toList();
    }

    static WriteToolProvider combineWriteTools(List<WriteToolProvider> providers) {
        if (providers == null || providers.isEmpty()) {
            return WriteToolProvider.none();
        }
        if (providers.size() == 1) {
            return providers.get(0);
        }
        return request -> providers.stream()
            .flatMap(provider -> provider.toolsFor(request).stream())
            .toList();
    }

    AgentRuntime createRuntime(
        ReadOnlyToolProvider tools,
        String apiKey,
        String modelName,
        String baseUrl,
        String systemPrompt,
        int maxIters,
        int maxRetries
    ) {
        return createRuntime(
            tools, WriteToolProvider.none(), ToolApprovalGate.denyAll(),
            apiKey, modelName, baseUrl, systemPrompt, maxIters, maxRetries);
    }

    AgentRuntime createRuntime(
        ReadOnlyToolProvider tools,
        WriteToolProvider writeTools,
        ToolApprovalGate approvalGate,
        String apiKey,
        String modelName,
        String baseUrl,
        String systemPrompt,
        int maxIters,
        int maxRetries
    ) {
        return createRuntime(
            tools, writeTools, approvalGate, WriteExecutionLedger.inMemory(),
            apiKey, modelName, baseUrl, systemPrompt, maxIters, maxRetries);
    }

    AgentRuntime createRuntime(
        ReadOnlyToolProvider tools,
        WriteToolProvider writeTools,
        ToolApprovalGate approvalGate,
        WriteExecutionLedger executionLedger,
        String apiKey,
        String modelName,
        String baseUrl,
        String systemPrompt,
        int maxIters,
        int maxRetries
    ) {
        return createRuntime(
            tools, writeTools, approvalGate, executionLedger, false, null,
            apiKey, modelName, baseUrl, systemPrompt, maxIters, maxRetries);
    }

    AgentRuntime createRuntime(
        ReadOnlyToolProvider tools,
        WriteToolProvider writeTools,
        ToolApprovalGate approvalGate,
        WriteExecutionLedger executionLedger,
        boolean durableResume,
        ApprovalSuspensionService suspensionService,
        String apiKey,
        String modelName,
        String baseUrl,
        String systemPrompt,
        int maxIters,
        int maxRetries
    ) {
        ModelRegistry registry = ModelRegistry.single(
            buildModel(apiKey, modelName, baseUrl), maxIters, maxRetries);
        return createRuntime(
            tools, writeTools, approvalGate, executionLedger, durableResume,
            suspensionService, registry, systemPrompt);
    }

    AgentRuntime createRuntime(
        ReadOnlyToolProvider tools,
        WriteToolProvider writeTools,
        ToolApprovalGate approvalGate,
        WriteExecutionLedger executionLedger,
        boolean durableResume,
        ApprovalSuspensionService suspensionService,
        ModelRegistry registry,
        String systemPrompt
    ) {
        return new AgentScopeRuntime(
            registry, systemPrompt, tools, writeTools, approvalGate,
            executionLedger, durableResume, suspensionService);
    }

    private static Model buildModel(
        String apiKey,
        String modelName,
        String baseUrl
    ) {
        return buildModel("dashscope", apiKey, modelName, baseUrl);
    }

    private static Model buildModel(
        String provider,
        String apiKey,
        String modelName,
        String baseUrl
    ) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                "agentx.agentscope.api-key (DASHSCOPE_API_KEY) is required when agentx.runtime=agentscope");
        }
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalStateException("A provider model name is required");
        }
        if (OpenAiCompatibleChatModel.PROVIDER.equalsIgnoreCase(provider)) {
            if (baseUrl == null || baseUrl.isBlank()) {
                throw new IllegalStateException(
                    "A base URL is required for openai-compatible models");
            }
            return new OpenAiCompatibleChatModel(baseUrl, apiKey, modelName);
        }
        if (!"dashscope".equalsIgnoreCase(provider)) {
            throw new IllegalStateException("Unsupported model provider: " + provider);
        }
        DashScopeChatModel.Builder builder = DashScopeChatModel.builder()
            .apiKey(apiKey)
            .modelName(modelName)
            .stream(true);
        if (baseUrl != null && !baseUrl.isBlank()) {
            builder.baseUrl(baseUrl);
        }
        return builder.build();
    }
}
