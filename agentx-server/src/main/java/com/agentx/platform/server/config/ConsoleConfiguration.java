package com.agentx.platform.server.config;

import com.agentx.platform.connector.mcp.McpConnector;
import com.agentx.platform.core.agent.AgentCatalog;
import com.agentx.platform.core.agent.AgentDefinitionStore;
import com.agentx.platform.core.agent.AgentService;
import com.agentx.platform.core.agent.PersistentAgentCatalog;
import com.agentx.platform.core.agent.ReadOnlyToolCatalog;
import com.agentx.platform.core.console.AdminAuditService;
import com.agentx.platform.core.console.AdminAuditStore;
import com.agentx.platform.core.console.ConsoleLoginRateLimiter;
import com.agentx.platform.core.console.ConsoleSessionStore;
import com.agentx.platform.core.knowledge.KnowledgeBindingValidator;
import com.agentx.platform.persistence.jdbc.JdbcAgentDefinitionStore;
import com.agentx.platform.persistence.jdbc.JdbcAdminAuditStore;
import com.agentx.platform.persistence.jdbc.JdbcConsoleLoginRateLimiter;
import com.agentx.platform.persistence.jdbc.JdbcConsoleSessionStore;
import com.agentx.platform.server.console.ConsoleAuthProvider;
import com.agentx.platform.server.console.ConfiguredReadOnlyToolCatalog;
import com.agentx.platform.server.console.LocalConsoleAuthProvider;
import org.springframework.beans.factory.ObjectProvider;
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
    ConsoleAuthProvider consoleAuthProvider(ConsoleProperties properties) {
        return new LocalConsoleAuthProvider(properties);
    }

    @Bean
    @DependsOn("schemaMigrator")
    ConsoleSessionStore consoleSessionStore(JdbcTemplate jdbc) {
        return new JdbcConsoleSessionStore(jdbc);
    }

    @Bean
    @DependsOn("schemaMigrator")
    ConsoleLoginRateLimiter consoleLoginRateLimiter(JdbcTemplate jdbc) {
        return new JdbcConsoleLoginRateLimiter(jdbc);
    }

    @Bean
    @DependsOn("schemaMigrator")
    AdminAuditStore adminAuditStore(JdbcTemplate jdbc) {
        return new JdbcAdminAuditStore(jdbc);
    }

    @Bean
    AdminAuditService adminAuditService(AdminAuditStore store, Clock clock) {
        return new AdminAuditService(store, clock);
    }

    @Bean
    AgentService agentService(
        AgentDefinitionStore store,
        ReadOnlyToolCatalog toolCatalog,
        AgentModelsProperties modelProperties,
        KnowledgeBindingValidator knowledgeBindings,
        Clock clock
    ) {
        return new AgentService(
            store, toolCatalog, java.util.Set.copyOf(modelProperties.normalizedModelRefs()),
            clock, knowledgeBindings);
    }

    @Bean
    AgentCatalog agentCatalog(AgentDefinitionStore store) {
        return new PersistentAgentCatalog(store);
    }

}
