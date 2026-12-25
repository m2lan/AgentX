package com.agentx.platform.server.config;

import com.agentx.platform.connector.http.HttpReadOnlyToolConfig;
import com.agentx.platform.connector.http.HttpReadOnlyToolProvider;
import com.agentx.platform.connector.http.HttpWriteToolConfig;
import com.agentx.platform.connector.http.HttpWriteToolProvider;
import com.agentx.platform.connector.http.OpenApiReadOnlyImport;
import com.agentx.platform.connector.http.OpenApiReadOnlyToolImporter;
import com.agentx.platform.connector.http.OpenApiWriteImport;
import com.agentx.platform.connector.http.OpenApiWriteToolImporter;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.WriteToolProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

    private static final int MAX_OPENAPI_SPEC_BYTES = 2 * 1024 * 1024;

    @Bean
    ReadOnlyToolProvider httpReadOnlyToolProvider(
        HttpConnectorProperties properties,
        ObjectProvider<DelegatedCredentialProvider> credentialProviders
    ) {
        return buildReadOnlyToolProvider(
            properties, CredentialProviderWiring.combine(credentialProviders));
    }

    ReadOnlyToolProvider buildReadOnlyToolProvider(
        HttpConnectorProperties properties,
        DelegatedCredentialProvider credentialProvider
    ) {
        validateNonEmpty(properties);
        Set<String> names = allNames(properties);
        List<HttpReadOnlyToolConfig> configs = new ArrayList<>(
            importedReadOnlyConfigs(properties, names));
        for (HttpConnectorProperties.Tool tool : properties.getTools()) {
            try {
                HttpReadOnlyToolConfig config = toConfig(tool);
                addName(names, config.name());
                configs.add(config);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(
                    "Invalid agentx.connectors.http tool '" + tool.getName() + "': "
                        + e.getMessage(), e);
            }
        }
        if (configs.isEmpty()) {
            return ReadOnlyToolProvider.none();
        }
        requireCredentialProvider(configs.stream().anyMatch(c -> c.credentialHeader() != null),
            credentialProvider);
        return new HttpReadOnlyToolProvider(configs, credentialProvider);
    }

    @Bean
    WriteToolProvider httpWriteToolProvider(
        HttpConnectorProperties properties,
        ObjectProvider<DelegatedCredentialProvider> credentialProviders
    ) {
        return buildWriteToolProvider(
            properties, CredentialProviderWiring.combine(credentialProviders));
    }

    WriteToolProvider buildWriteToolProvider(
        HttpConnectorProperties properties,
        DelegatedCredentialProvider credentialProvider
    ) {
        validateNonEmpty(properties);
        Set<String> names = allNames(properties);
        List<HttpWriteToolConfig> configs =
            new ArrayList<>(importedWriteConfigs(properties, names));
        for (HttpConnectorProperties.WriteTool tool : properties.getWriteTools()) {
            try {
                HttpWriteToolConfig config = toConfig(tool);
                addName(names, config.name());
                configs.add(config);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(
                    "Invalid agentx.connectors.http write-tool '" + tool.getName() + "': "
                        + e.getMessage(), e);
            }
        }
        if (configs.isEmpty()) {
            return WriteToolProvider.none();
        }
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
        if (properties.getTools().isEmpty() && properties.getWriteTools().isEmpty()
            && properties.getOpenapi().isEmpty() && properties.getOpenapiWrite().isEmpty()) {
            throw new IllegalStateException(
                "agentx.connectors.http.enabled=true requires at least one configured "
                    + "tool, write-tool, openapi or openapi-write import");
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
        for (HttpConnectorProperties.OpenApi openApi : properties.getOpenapi()) {
            requireAllowedOperationIds(openApi, "openapi");
            for (String operationId : openApi.getAllowedOperationIds()) {
                addName(names, operationId);
            }
        }
        for (HttpConnectorProperties.OpenApiWrite openApi : properties.getOpenapiWrite()) {
            requireAllowedOperationIds(openApi, "openapi-write");
            for (String operationId : openApi.getAllowedOperationIds()) {
                addName(names, operationId);
            }
        }
        return new HashSet<>();
    }

    private static void requireAllowedOperationIds(
        HttpConnectorProperties.OpenApi openApi,
        String kind
    ) {
        if (openApi.getAllowedOperationIds() == null
            || openApi.getAllowedOperationIds().isEmpty()) {
            throw new IllegalArgumentException(
                "agentx.connectors.http " + kind + " '" + openApiLabel(openApi)
                    + "' must explicitly name at least one allowed-operation-id");
        }
    }

    private List<HttpReadOnlyToolConfig> importedReadOnlyConfigs(
        HttpConnectorProperties properties,
        Set<String> names
    ) {
        if (properties.getOpenapi().isEmpty()) {
            return List.of();
        }
        ResourceLoader loader = new DefaultResourceLoader();
        List<HttpReadOnlyToolConfig> configs = new ArrayList<>();
        for (HttpConnectorProperties.OpenApi openApi : properties.getOpenapi()) {
            String label = openApiLabel(openApi);
            try {
                Map<String, Object> document =
                    readOpenApiDocument(loader, openApi.getLocation());
                List<HttpReadOnlyToolConfig> imported = OpenApiReadOnlyToolImporter.importTools(
                    document, toImport(openApi, label));
                for (HttpReadOnlyToolConfig config : imported) {
                    addName(names, config.name());
                    configs.add(config);
                }
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(
                    "Invalid agentx.connectors.http openapi '" + label + "': "
                        + e.getMessage(), e);
            }
        }
        return configs;
    }

    private static OpenApiReadOnlyImport toImport(
        HttpConnectorProperties.OpenApi openApi,
        String label
    ) {
        return new OpenApiReadOnlyImport(
            label,
            new LinkedHashSet<>(openApi.getAllowedOperationIds()),
            parseBaseUri(openApi.getBaseUrl()),
            openApi.getHeaders(),
            openApi.getCredentialHeader(),
            set(openApi.getAllowedTenants()),
            set(openApi.getAllowedWorkspaces()),
            set(openApi.getAllowedAgents()),
            set(openApi.getAllowedUsers()),
            set(openApi.getAllowedRoles()),
            Duration.ofMillis(openApi.getConnectTimeoutMs()),
            Duration.ofMillis(openApi.getRequestTimeoutMs()),
            openApi.getMaxResponseBytes()
        );
    }

    private List<HttpWriteToolConfig> importedWriteConfigs(
        HttpConnectorProperties properties,
        Set<String> names
    ) {
        if (properties.getOpenapiWrite().isEmpty()) {
            return List.of();
        }
        ResourceLoader loader = new DefaultResourceLoader();
        List<HttpWriteToolConfig> configs = new ArrayList<>();
        for (HttpConnectorProperties.OpenApiWrite openApi : properties.getOpenapiWrite()) {
            String label = openApiLabel(openApi);
            try {
                Map<String, Object> document =
                    readOpenApiDocument(loader, openApi.getLocation());
                List<HttpWriteToolConfig> imported = OpenApiWriteToolImporter.importTools(
                    document, toWriteImport(openApi, label));
                for (HttpWriteToolConfig config : imported) {
                    addName(names, config.name());
                    configs.add(config);
                }
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(
                    "Invalid agentx.connectors.http openapi-write '" + label + "': "
                        + e.getMessage(), e);
            }
        }
        return configs;
    }

    private static OpenApiWriteImport toWriteImport(
        HttpConnectorProperties.OpenApiWrite openApi,
        String label
    ) {
        return new OpenApiWriteImport(
            label,
            new LinkedHashSet<>(openApi.getAllowedOperationIds()),
            parseBaseUri(openApi.getBaseUrl()),
            openApi.getHeaders(),
            openApi.getIdempotencyHeader(),
            openApi.getCredentialHeader(),
            set(openApi.getAllowedTenants()),
            set(openApi.getAllowedWorkspaces()),
            set(openApi.getAllowedAgents()),
            set(openApi.getAllowedUsers()),
            set(openApi.getAllowedRoles()),
            Duration.ofMillis(openApi.getConnectTimeoutMs()),
            Duration.ofMillis(openApi.getRequestTimeoutMs()),
            openApi.getMaxResponseBytes()
        );
    }

    private static URI parseBaseUri(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return null;
        }
        try {
            return URI.create(baseUrl.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("base-url is not a valid URI");
        }
    }

    private static Map<String, Object> readOpenApiDocument(
        ResourceLoader loader,
        String location
    ) {
        if (location == null || location.isBlank()) {
            throw new IllegalArgumentException("location must not be blank");
        }
        String trimmed = location.trim();
        if (!trimmed.startsWith("classpath:") && !trimmed.startsWith("file:")) {
            throw new IllegalArgumentException(
                "location must be a classpath: or file: resource; remote specs are not fetched");
        }
        Resource resource = loader.getResource(trimmed);
        if (!resource.exists()) {
            throw new IllegalArgumentException("OpenAPI location does not exist: " + trimmed);
        }
        try (InputStream input = resource.getInputStream()) {
            byte[] bytes = input.readNBytes(MAX_OPENAPI_SPEC_BYTES + 1);
            if (bytes.length > MAX_OPENAPI_SPEC_BYTES) {
                throw new IllegalArgumentException("OpenAPI document exceeds the size limit");
            }
            Map<String, Object> document;
            try {
                document = JsonMapper.builder().build().readValue(
                    new String(bytes, StandardCharsets.UTF_8),
                    new TypeReference<Map<String, Object>>() {
                    });
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("OpenAPI document is not valid JSON");
            }
            if (document == null) {
                throw new IllegalArgumentException("OpenAPI document must be a JSON object");
            }
            return document;
        } catch (IOException e) {
            throw new IllegalArgumentException("OpenAPI location could not be read: " + trimmed);
        }
    }

    private static String openApiLabel(HttpConnectorProperties.OpenApi openApi) {
        return openApi.getName() == null || openApi.getName().isBlank()
            ? String.valueOf(openApi.getLocation()) : openApi.getName();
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
