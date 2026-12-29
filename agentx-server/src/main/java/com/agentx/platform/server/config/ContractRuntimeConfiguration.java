package com.agentx.platform.server.config;

import com.agentx.platform.core.policy.ConnectorAccessPolicy;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.WriteToolProvider;
import com.agentx.platform.server.runtime.ContractTestRuntime;
import com.agentx.platform.server.runtime.RuntimeToolChain;
import com.agentx.platform.knowledge.search.KnowledgeSearchToolProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Deterministic acceptance runtime (agentx.runtime=contract). It is not a
 * language model, performs no write and returns only a prompt digest plus the
 * tool names the same authorization chain gave it.
 */
@Configuration(proxyBeanMethods = false)
public class ContractRuntimeConfiguration {

    @Bean
    @ConditionalOnProperty(
        name = "agentx.runtime", havingValue = "contract", matchIfMissing = false)
    RuntimeToolChain runtimeToolChain(
        List<ReadOnlyToolProvider> readOnlyProviders,
        List<WriteToolProvider> writeProviders,
        ConnectorAccessPolicy accessPolicy,
        ObjectProvider<KnowledgeSearchToolProvider> knowledgeToolProvider
    ) {
        return new RuntimeToolChain(
            readOnlyProviders, writeProviders, accessPolicy,
            knowledgeToolProvider.getIfAvailable());
    }

    @Bean
    @ConditionalOnProperty(
        name = "agentx.runtime", havingValue = "contract", matchIfMissing = false)
    ContractTestRuntime contractTestRuntime(RuntimeToolChain runtimeToolChain) {
        return new ContractTestRuntime(runtimeToolChain);
    }
}
