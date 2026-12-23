package com.agentx.platform.server.config;

import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.runtime.agentscope.AgentScopeRuntime;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.dashscope.DashScopeChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provider configuration is an outer-layer concern. AgentScope itself never
 * sees Spring or platform tenant types.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "agentx.runtime", havingValue = "agentscope")
public class AgentScopeRuntimeConfiguration {

    @Bean
    AgentRuntime agentScopeAgentRuntime(
        ObjectProvider<ReadOnlyToolProvider> toolProviders,
        @Value("${agentx.agentscope.api-key:}") String apiKey,
        @Value("${agentx.agentscope.model:qwen-plus}") String modelName,
        @Value("${agentx.agentscope.base-url:}") String baseUrl,
        @Value("${agentx.agentscope.system-prompt}") String systemPrompt,
        @Value("${agentx.agentscope.max-iters:4}") int maxIters,
        @Value("${agentx.agentscope.max-retries:1}") int maxRetries
    ) {
        return createRuntime(
            toolProviders.getIfAvailable(ReadOnlyToolProvider::none),
            apiKey, modelName, baseUrl, systemPrompt, maxIters, maxRetries);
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
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                "agentx.agentscope.api-key (DASHSCOPE_API_KEY) is required when agentx.runtime=agentscope");
        }
        DashScopeChatModel.Builder builder = DashScopeChatModel.builder()
            .apiKey(apiKey)
            .modelName(modelName)
            .stream(true);
        if (baseUrl != null && !baseUrl.isBlank()) {
            builder.baseUrl(baseUrl);
        }
        Model model = builder.build();
        return new AgentScopeRuntime(model, systemPrompt, maxIters, maxRetries, tools);
    }
}
