package com.agentx.platform.server.config;

import com.agentx.platform.connector.http.HttpReadOnlyToolConfig;
import com.agentx.platform.connector.http.HttpReadOnlyToolProvider;
import com.agentx.platform.connector.http.HttpWriteToolConfig;
import com.agentx.platform.connector.http.HttpWriteToolProvider;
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
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Binds explicit HTTP GET and HTTP write capabilities and exposes them only to
 * their declared tenant/workspace/agent/user scopes. Read and write tool names
 * must be distinct even before a run builds its Toolkit.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "agentx.connectors.http.enabled", havingValue = "true")
@EnableConfigurationProperties(HttpConnectorProperties.class)
public class HttpConnectorConfiguration {

    @Bean
    ReadOnlyToolProvider httpReadOnlyToolProvider(
        HttpConnectorProperties properties,
        ObjectProvider<DelegatedCredentialProvider> credentialProviders
    ) {
        return buildReadOnlyToolProvider(properties, credentialProviders.getIfAvailable());
    }

    ReadOnlyToolProvider buildReadOnlyToolProvider(
        HttpConnectorProperties properties,
        DelegatedCredentialProvider credentialProvider
    ) {
        validateNonEmpty(properties);
        if (properties.getTools().isEmpty()) {
            return ReadOnlyToolProvider.none();
        }
        Set<String> names = allNames(properties);
        List<HttpReadOnlyToolConfig> configs = properties.getTools().stream()
            .map(tool -> {
                try {
                    HttpReadOnlyToolConfig config = toConfig(tool);
                    addName(names, config.name());
                    return config;
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException(
                        "Invalid agentx.connectors.http tool '" + tool.getName() + "': "
                            + e.getMessage(), e);
                }
            })
            .toList();
        requireCredentialProvider(configs.stream().anyMatch(c -> c.credentialHeader() != null),
            credentialProvider);
        return new HttpReadOnlyToolProvider(configs, credentialProvider);
    }

    @Bean
    WriteToolProvider httpWriteToolProvider(
        HttpConnectorProperties properties,
        ObjectProvider<DelegatedCredentialProvider> credentialProviders
    ) {
        return buildWriteToolProvider(properties, credentialProviders.getIfAvailable());
    }

    WriteToolProvider buildWriteToolProvider(
        HttpConnectorProperties properties,
        DelegatedCredentialProvider credentialProvider
    ) {
        validateNonEmpty(properties);
        if (properties.getWriteTools().isEmpty()) {
            return WriteToolProvider.none();
        }
        Set<String> names = allNames(properties);
        List<HttpWriteToolConfig> configs = properties.getWriteTools().stream()
            .map(tool -> {
                try {
                    HttpWriteToolConfig config = toConfig(tool);
                    addName(names, config.name());
                    return config;
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException(
                        "Invalid agentx.connectors.http write-tool '" + tool.getName() + "': "
                            + e.getMessage(), e);
                }
            })
            .toList();
        requireCredentialProvider(configs.stream().anyMatch(c -> c.credentialHeader() != null),
            credentialProvider);
        return new HttpWriteToolProvider(configs, credentialProvider);
    }

    private static void requireCredentialProvider(
        boolean delegationConfigured,
        DelegatedCredentialProvider credentialProvider
    ) {
        if (delegationConfigured && credentialProvider == null) {
            throw new IllegalStateException(
                "agentx.connectors.http declares credential-header but no "
                    + "DelegatedCredentialProvider bean is available");
        }
    }

    private static void validateNonEmpty(HttpConnectorProperties properties) {
        if (properties.getTools().isEmpty() && properties.getWriteTools().isEmpty()) {
            throw new IllegalStateException(
                "agentx.connectors.http.enabled=true requires at least one configured tool or write-tool");
        }
    }

    /**
     * Pre-seed all raw names in lower case and reject duplicates across read
     * and write lists, independent of Spring bean initialization order.
     */
    private static Set<String> allNames(HttpConnectorProperties properties) {
        Set<String> names = new HashSet<>();
        for (HttpConnectorProperties.Tool tool : properties.getTools()) {
            addName(names, tool.getName());
        }
        for (HttpConnectorProperties.WriteTool tool : properties.getWriteTools()) {
            addName(names, tool.getName());
        }
        return new HashSet<>();
    }

    private static void addName(Set<String> names, String name) {
        String normalized = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (!names.add(normalized)) {
            throw new IllegalArgumentException("Duplicate HTTP tool name: " + name);
        }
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
            tool.getCredentialHeader(),
            set(tool.getAllowedTenants()),
            set(tool.getAllowedWorkspaces()),
            set(tool.getAllowedAgents()),
            set(tool.getAllowedUsers()),
            Duration.ofMillis(tool.getConnectTimeoutMs()),
            Duration.ofMillis(tool.getRequestTimeoutMs()),
            tool.getMaxResponseBytes(),
            set(tool.getAllowedRoles())
        );
    }

    private static HttpWriteToolConfig toConfig(HttpConnectorProperties.WriteTool tool) {
        if (tool.getBaseUrl() == null || tool.getBaseUrl().isBlank()) {
            throw new IllegalArgumentException("base-url must not be blank");
        }
        return new HttpWriteToolConfig(
            tool.getName(),
            tool.getDescription(),
            tool.getMethod(),
            URI.create(tool.getBaseUrl()),
            tool.getPath(),
            tool.getInputSchema(),
            tool.getQuery(),
            tool.getBody(),
            tool.getHeaders(),
            tool.getIdempotencyHeader(),
            tool.getCredentialHeader(),
            set(tool.getAllowedTenants()),
            set(tool.getAllowedWorkspaces()),
            set(tool.getAllowedAgents()),
            set(tool.getAllowedUsers()),
            Duration.ofMillis(tool.getConnectTimeoutMs()),
            Duration.ofMillis(tool.getRequestTimeoutMs()),
            tool.getMaxResponseBytes(),
            set(tool.getAllowedRoles())
        );
    }

    private static Set<String> set(List<String> values) {
        return values == null
            ? Set.of()
            : Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }
}
