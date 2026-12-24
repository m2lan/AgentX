package com.agentx.platform.connector.http;

import com.agentx.platform.core.tool.ToolResult;

import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Explicit configuration for one HTTP GET capability. The model only sees the
 * name, description and input schema; base URI, path template, query mapping
 * and headers are host configuration and cannot be overridden by arguments.
 * When {@code credentialHeader} is set, its value is resolved per invocation
 * from a host {@code DelegatedCredentialProvider} instead of static headers.
 */
public record HttpReadOnlyToolConfig(
    String name,
    String description,
    URI baseUri,
    String pathTemplate,
    Map<String, Object> inputSchema,
    Map<String, String> queryParameters,
    Map<String, String> headers,
    String credentialHeader,
    Set<String> allowedTenants,
    Set<String> allowedWorkspaces,
    Set<String> allowedAgents,
    Set<String> allowedUsers,
    Duration connectTimeout,
    Duration requestTimeout,
    int maxResponseBytes,
    Set<String> allowedRoles
) {

    public HttpReadOnlyToolConfig {
        Objects.requireNonNull(baseUri, "baseUri");
        if (!baseUri.isAbsolute()
            || (!"http".equalsIgnoreCase(baseUri.getScheme())
                && !"https".equalsIgnoreCase(baseUri.getScheme()))
            || baseUri.getHost() == null
            || baseUri.getRawUserInfo() != null
            || baseUri.getRawQuery() != null
            || baseUri.getRawFragment() != null) {
            throw new IllegalArgumentException(
                "baseUri must be an absolute http(s) origin/path without credentials, query or fragment");
        }
        if (pathTemplate == null
            || !pathTemplate.startsWith("/")
            || pathTemplate.contains("?")
            || pathTemplate.contains("#")
            || pathTemplate.contains("\\")
            || pathTemplate.contains("://")) {
            throw new IllegalArgumentException("pathTemplate must be a relative path beginning with '/'");
        }
        inputSchema = inputSchema == null ? Map.of() : immutable(inputSchema);
        queryParameters = queryParameters == null ? Map.of() : immutableStringMap(queryParameters);
        headers = headers == null ? Map.of() : immutableStringMap(headers);
        credentialHeader = credentialHeader == null ? null : credentialHeader.trim();
        if (credentialHeader != null) {
            if (credentialHeader.isEmpty()) {
                throw new IllegalArgumentException("credentialHeader must not be blank");
            }
            HttpToolSupport.validateCredentialHeader(credentialHeader);
            for (String headerName : headers.keySet()) {
                if (headerName != null && headerName.equalsIgnoreCase(credentialHeader)) {
                    throw new IllegalArgumentException(
                        "credentialHeader must not also be configured as a static header");
                }
            }
        }
        allowedTenants = immutableSet(allowedTenants);
        allowedWorkspaces = immutableSet(allowedWorkspaces);
        allowedAgents = immutableSet(allowedAgents);
        allowedUsers = immutableSet(allowedUsers);
        allowedRoles = immutableSet(allowedRoles);
        if (allowedTenants.isEmpty()) {
            throw new IllegalArgumentException("allowedTenants must explicitly name at least one tenant");
        }
        for (String tenant : allowedTenants) {
            requireScopeValue(tenant, "allowedTenants");
        }
        for (String workspace : allowedWorkspaces) {
            requireScopeValue(workspace, "allowedWorkspaces");
        }
        for (String agent : allowedAgents) {
            requireScopeValue(agent, "allowedAgents");
        }
        for (String user : allowedUsers) {
            requireScopeValue(user, "allowedUsers");
        }
        for (String role : allowedRoles) {
            requireScopeValue(role, "allowedRoles");
        }
        requirePositive(connectTimeout, "connectTimeout");
        requirePositive(requestTimeout, "requestTimeout");
        if (maxResponseBytes < 1 || maxResponseBytes > ToolResult.MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException(
                "maxResponseBytes must be between 1 and " + ToolResult.MAX_CONTENT_LENGTH);
        }
    }

    /**
     * Compatibility constructor for callers that do not use delegated
     * credentials.
     */
    public HttpReadOnlyToolConfig(
        String name,
        String description,
        URI baseUri,
        String pathTemplate,
        Map<String, Object> inputSchema,
        Map<String, String> queryParameters,
        Map<String, String> headers,
        Set<String> allowedTenants,
        Set<String> allowedWorkspaces,
        Set<String> allowedAgents,
        Set<String> allowedUsers,
        Duration connectTimeout,
        Duration requestTimeout,
        int maxResponseBytes
    ) {
        this(
            name, description, baseUri, pathTemplate, inputSchema, queryParameters, headers, null,
            allowedTenants, allowedWorkspaces, allowedAgents, allowedUsers,
            connectTimeout, requestTimeout, maxResponseBytes, Set.of());
    }

    /**
     * Compatibility constructor for callers that do not restrict tool access
     * by the run's role snapshot.
     */
    public HttpReadOnlyToolConfig(
        String name,
        String description,
        URI baseUri,
        String pathTemplate,
        Map<String, Object> inputSchema,
        Map<String, String> queryParameters,
        Map<String, String> headers,
        String credentialHeader,
        Set<String> allowedTenants,
        Set<String> allowedWorkspaces,
        Set<String> allowedAgents,
        Set<String> allowedUsers,
        Duration connectTimeout,
        Duration requestTimeout,
        int maxResponseBytes
    ) {
        this(
            name, description, baseUri, pathTemplate, inputSchema, queryParameters, headers,
            credentialHeader, allowedTenants, allowedWorkspaces, allowedAgents, allowedUsers,
            connectTimeout, requestTimeout, maxResponseBytes, Set.of());
    }

    /**
     * Header values frequently contain credentials. Do not include them in log
     * messages or exception text.
     */
    @Override
    public String toString() {
        return "HttpReadOnlyToolConfig[name=" + name + ", baseUri=" + baseUri
            + ", pathTemplate=" + pathTemplate + "]";
    }

    private static void requirePositive(Duration duration, String field) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }

    private static void requireScopeValue(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not contain blank values");
        }
    }

    private static Set<String> immutableSet(Set<String> values) {
        return values == null
            ? Set.of()
            : Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }

    private static Map<String, Object> immutable(Map<String, Object> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    private static Map<String, String> immutableStringMap(Map<String, String> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
}
