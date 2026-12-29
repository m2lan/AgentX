package com.agentx.platform.server.config;

import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.approval.ToolApprovalGate;
import com.agentx.platform.core.policy.ConnectorAccessPolicy;
import com.agentx.platform.core.policy.PolicyEnforcedReadOnlyToolProvider;
import com.agentx.platform.core.policy.PolicyEnforcedWriteToolProvider;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.ManagedAgentReadOnlyTools;
import com.agentx.platform.core.tool.WriteToolProvider;
import com.agentx.platform.runtime.agentscope.AgentScopeRuntime;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.dashscope.DashScopeChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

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
        ConnectorAccessPolicy accessPolicy,
        @Value("${agentx.agentscope.api-key:}") String apiKey,
        @Value("${agentx.agentscope.model:qwen-plus}") String modelName,
        @Value("${agentx.agentscope.base-url:}") String baseUrl,
        @Value("${agentx.agentscope.system-prompt}") String systemPrompt,
        @Value("${agentx.agentscope.max-iters:4}") int maxIters,
        @Value("${agentx.agentscope.max-retries:1}") int maxRetries,
        @Value("${agentx.agents.model-refs:default}") String modelRefs
    ) {
        if (ConsoleConfiguration.parseModelRefs(modelRefs).size() > 1) {
            throw new IllegalStateException(
                "AgentScope runtime currently supports a single modelRef in "
                    + "agentx.agents.model-refs; multi-model routing is not yet enabled");
        }
        return createRuntime(
            ManagedAgentReadOnlyTools.enforce(
                PolicyEnforcedReadOnlyToolProvider.enforce(
                    combineTools(toolProviders), accessPolicy)),
            PolicyEnforcedWriteToolProvider.enforce(
                combineWriteTools(writeToolProviders), accessPolicy),
            approvalGate,
            apiKey, modelName, baseUrl, systemPrompt, maxIters, maxRetries);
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
        return new AgentScopeRuntime(
            model, systemPrompt, maxIters, maxRetries, tools, writeTools, approvalGate);
    }
}
