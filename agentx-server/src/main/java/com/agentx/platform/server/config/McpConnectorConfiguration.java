package com.agentx.platform.server.config;

import com.agentx.platform.connector.mcp.McpConnector;
import com.agentx.platform.connector.mcp.McpRefreshScheduler;
import com.agentx.platform.connector.mcp.McpServerConfig;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.WriteToolProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Binds explicit MCP server configuration and exposes allowlisted discovered
 * tools through the existing read-only and write provider ports. Discovery is
 * a startup action; there is no dynamic tool refresh or model-driven server,
 * URL or header selection.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "agentx.connectors.mcp.enabled", havingValue = "true")
@EnableConfigurationProperties(McpConnectorProperties.class)
public class McpConnectorConfiguration {

    @Bean
    McpConnector mcpConnector(
        McpConnectorProperties properties,
        ObjectProvider<HttpConnectorProperties> httpProperties,
        ObjectProvider<DelegatedCredentialProvider> credentialProviders
    ) {
        return buildConnector(
            properties,
            httpProperties.getIfAvailable(),
            CredentialProviderWiring.combine(credentialProviders)
        );
    }

    @Bean
    ReadOnlyToolProvider mcpReadOnlyToolProvider(McpConnector connector) {
        return connector.readOnlyToolProvider();
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    @ConditionalOnProperty(
        prefix = "agentx.connectors.mcp.refresh", name = "enabled", havingValue = "true")
    McpRefreshScheduler mcpRefreshScheduler(
        McpConnector connector,
        McpConnectorProperties properties
    ) {
        return new McpRefreshScheduler(connector, properties.getRefresh().getIntervalMs());
    }

    @Bean
    WriteToolProvider mcpWriteToolProvider(McpConnector connector) {
        return connector.writeToolProvider();
    }

    static McpConnector buildConnector(
        McpConnectorProperties properties,
        HttpConnectorProperties httpProperties
    ) {
        return buildConnector(properties, httpProperties, null);
    }

    static McpConnector buildConnector(
        McpConnectorProperties properties,
        HttpConnectorProperties httpProperties,
        DelegatedCredentialProvider credentialProvider
    ) {
        if (properties.getServers() == null || properties.getServers().isEmpty()) {
            throw new IllegalStateException(
                "agentx.connectors.mcp.enabled=true requires at least one configured server");
        }
        List<McpServerConfig> configs = new ArrayList<>();
        for (McpConnectorProperties.Server server : properties.getServers()) {
            String label = server == null ? null : server.getName();
            try {
                configs.add(toConfig(server));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(
                    "Invalid agentx.connectors.mcp server '" + label + "': " + e.getMessage(), e);
            }
        }
        return new McpConnector(configs, httpToolNames(httpProperties), credentialProvider);
    }

    private static McpServerConfig toConfig(McpConnectorProperties.Server server) {
        if (server == null) {
            throw new IllegalArgumentException("server entry must not be null");
        }
        if (server.getUrl() == null || server.getUrl().isBlank()) {
            throw new IllegalArgumentException("url must not be blank");
        }
        URI endpoint;
        try {
            endpoint = URI.create(server.getUrl().trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("url is not a valid URI");
        }
        return new McpServerConfig(
            server.getName(),
            endpoint,
            server.getHeaders(),
            set(server.getAllowedTools()),
            set(server.getReadOnlyTools()),
            set(server.getAllowedTenants()),
            set(server.getAllowedWorkspaces()),
            set(server.getAllowedAgents()),
            set(server.getAllowedUsers()),
            set(server.getAllowedRoles()),
            Duration.ofMillis(server.getConnectTimeoutMs()),
            Duration.ofMillis(server.getRequestTimeoutMs()),
            server.getMaxResponseBytes(),
            server.getCredentialHeader()
        );
    }

    private static Set<String> httpToolNames(HttpConnectorProperties properties) {
        if (properties == null) {
            return Set.of();
        }
        Set<String> names = new HashSet<>();
        for (HttpConnectorProperties.Tool tool : properties.getTools()) {
            addLowerName(names, tool.getName());
        }
        for (HttpConnectorProperties.WriteTool tool : properties.getWriteTools()) {
            addLowerName(names, tool.getName());
        }
        for (HttpConnectorProperties.OpenApi openApi : properties.getOpenapi()) {
            for (String operationId : openApi.getAllowedOperationIds()) {
                addLowerName(names, operationId);
            }
        }
        for (HttpConnectorProperties.OpenApiWrite openApi : properties.getOpenapiWrite()) {
            for (String operationId : openApi.getAllowedOperationIds()) {
                addLowerName(names, operationId);
            }
        }
        return Collections.unmodifiableSet(names);
    }

    private static void addLowerName(Set<String> names, String name) {
        if (name != null) {
            names.add(name.toLowerCase(Locale.ROOT));
        }
    }

    private static Set<String> set(List<String> values) {
        return values == null
            ? Set.of()
            : Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }
}
