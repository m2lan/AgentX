package com.agentx.platform.server.config;

import com.agentx.platform.connector.mcp.McpConnector;
import com.agentx.platform.core.agent.AgentCatalog;
import com.agentx.platform.core.agent.AgentDefinitionStore;
import com.agentx.platform.core.agent.AgentService;
import com.agentx.platform.core.agent.PersistentAgentCatalog;
import com.agentx.platform.core.agent.ReadOnlyToolCatalog;
import com.agentx.platform.persistence.jdbc.JdbcAgentDefinitionStore;
import com.agentx.platform.server.console.ConfiguredReadOnlyToolCatalog;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ConsoleProperties.class)
public class ConsoleConfiguration {

    @Bean
    @DependsOn("schemaMigrator")
    AgentDefinitionStore agentDefinitionStore(
        JdbcTemplate jdbc,
        PlatformTransactionManager transactions,
        ObjectMapper json
    ) {
        return new JdbcAgentDefinitionStore(
            jdbc, new TransactionTemplate(transactions), json);
    }

    @Bean
    ReadOnlyToolCatalog readOnlyToolCatalog(
        Environment environment,
        ObjectProvider<HttpConnectorProperties> http,
        ObjectProvider<McpConnectorProperties> mcp,
        ObjectProvider<McpConnector> mcpConnector
    ) {
        boolean httpEnabled = environment.getProperty(
            "agentx.connectors.http.enabled", Boolean.class, false);
        boolean mcpEnabled = environment.getProperty(
            "agentx.connectors.mcp.enabled", Boolean.class, false);
        return new ConfiguredReadOnlyToolCatalog(
            httpEnabled ? http.getIfAvailable() : null,
            mcpEnabled ? mcp.getIfAvailable() : null,
            mcpEnabled ? mcpConnector.getIfAvailable() : null
        );
    }

    @Bean
    AgentService agentService(
        AgentDefinitionStore store,
        ReadOnlyToolCatalog toolCatalog,
        @Value("${agentx.agents.model-refs:default}") String modelRefs,
        Clock clock
    ) {
        return new AgentService(store, toolCatalog, parseModelRefs(modelRefs), clock);
    }

    @Bean
    AgentCatalog agentCatalog(AgentDefinitionStore store) {
        return new PersistentAgentCatalog(store);
    }

    static java.util.Set<String> parseModelRefs(String raw) {
        List<String> values = new ArrayList<>();
        if (raw != null) {
            for (String part : raw.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty() && !values.contains(trimmed)) {
                    values.add(trimmed);
                }
            }
        }
        if (values.isEmpty()) {
            throw new IllegalArgumentException("agentx.agents.model-refs must contain at least one model reference");
        }
        return java.util.Set.copyOf(values);
    }
}
