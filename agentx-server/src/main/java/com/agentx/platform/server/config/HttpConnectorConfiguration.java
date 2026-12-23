package com.agentx.platform.server.config;

import com.agentx.platform.connector.http.HttpReadOnlyToolConfig;
import com.agentx.platform.connector.http.HttpReadOnlyToolProvider;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Binds explicit HTTP GET capabilities and exposes them only to their declared
 * tenant/workspace/agent/user scopes.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "agentx.connectors.http.enabled", havingValue = "true")
@EnableConfigurationProperties(HttpConnectorProperties.class)
public class HttpConnectorConfiguration {

    @Bean
    ReadOnlyToolProvider httpReadOnlyToolProvider(HttpConnectorProperties properties) {
        if (properties.getTools().isEmpty()) {
            throw new IllegalStateException(
                "agentx.connectors.http.enabled=true requires at least one configured tool");
        }
        Set<String> names = new HashSet<>();
        List<HttpReadOnlyToolConfig> configs = properties.getTools().stream()
            .map(tool -> {
                try {
                    HttpReadOnlyToolConfig config = toConfig(tool);
                    if (!names.add(config.name().toLowerCase(Locale.ROOT))) {
                        throw new IllegalArgumentException("Duplicate HTTP tool name: " + config.name());
                    }
                    return config;
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException(
                        "Invalid agentx.connectors.http tool '" + tool.getName() + "': "
                            + e.getMessage(), e);
                }
            })
            .toList();
        return new HttpReadOnlyToolProvider(configs);
    }

    private static HttpReadOnlyToolConfig toConfig(HttpConnectorProperties.Tool tool) {
        if (tool.getBaseUrl() == null || tool.getBaseUrl().isBlank()) {
            throw new IllegalArgumentException("base-url must not be blank");
        }
        return new HttpReadOnlyToolConfig(
            tool.getName(),
            tool.getDescription(),
            URI.create(tool.getBaseUrl()),
            tool.getPath(),
            tool.getInputSchema(),
            tool.getQuery(),
            tool.getHeaders(),
            set(tool.getAllowedTenants()),
            set(tool.getAllowedWorkspaces()),
            set(tool.getAllowedAgents()),
            set(tool.getAllowedUsers()),
            Duration.ofMillis(tool.getConnectTimeoutMs()),
            Duration.ofMillis(tool.getRequestTimeoutMs()),
            tool.getMaxResponseBytes()
        );
    }

    private static Set<String> set(List<String> values) {
        return values == null
            ? Set.of()
            : java.util.Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }
}
