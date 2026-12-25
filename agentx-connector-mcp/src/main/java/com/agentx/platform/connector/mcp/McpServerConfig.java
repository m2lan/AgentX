package com.agentx.platform.connector.mcp;

import com.agentx.platform.core.tool.ToolResult;

import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Explicit configuration for one MCP server reached over Streamable HTTP.
 * Everything security-relevant (endpoint, static headers, allowed tool names,
 * read-only classification, scopes and limits) is administrator configuration,
 * never tool annotations or model arguments.
 */
public record McpServerConfig(
    String name,
    URI endpoint,
    Map<String, String> headers,
    Set<String> allowedTools,
    Set<String> readOnlyTools,
    Set<String> allowedTenants,
    Set<String> allowedWorkspaces,
    Set<String> allowedAgents,
    Set<String> allowedUsers,
    Set<String> allowedRoles,
    Duration connectTimeout,
    Duration requestTimeout,
    int maxResponseBytes,
    String credentialHeader
) {

    private static final Pattern TOOL_NAME = Pattern.compile("[a-zA-Z][a-zA-Z0-9_-]{0,63}");
    private static final Pattern HEADER_NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");
    private static final Set<String> RESERVED_HEADERS = Set.of(
        "host", "content-length", "transfer-encoding", "connection", "expect", "upgrade",
        "content-type", "accept", "mcp-session-id", "mcp-protocol-version"
    );

    public McpServerConfig {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        Objects.requireNonNull(endpoint, "endpoint");
        if (!endpoint.isAbsolute()
            || (!"http".equalsIgnoreCase(endpoint.getScheme())
                && !"https".equalsIgnoreCase(endpoint.getScheme()))
            || endpoint.getHost() == null
            || endpoint.getRawUserInfo() != null
            || endpoint.getRawQuery() != null
            || endpoint.getRawFragment() != null) {
            throw new IllegalArgumentException(
                "endpoint must be an absolute http(s) URL without credentials, query or fragment");
        }
        headers = immutableHeaders(headers);
        allowedTools = immutableSet(allowedTools);
        readOnlyTools = immutableSet(readOnlyTools);
        allowedTenants = immutableSet(allowedTenants);
        allowedWorkspaces = immutableSet(allowedWorkspaces);
        allowedAgents = immutableSet(allowedAgents);
        allowedUsers = immutableSet(allowedUsers);
        allowedRoles = immutableSet(allowedRoles);
        if (allowedTools.isEmpty()) {
            throw new IllegalArgumentException("allowedTools must explicitly name at least one tool");
        }
        for (String tool : allowedTools) {
            if (tool == null || !TOOL_NAME.matcher(tool).matches()) {
                throw new IllegalArgumentException(
                    "allowedTools contains an invalid platform tool name: " + tool);
            }
        }
        for (String tool : readOnlyTools) {
            if (!allowedTools.contains(tool)) {
                throw new IllegalArgumentException(
                    "readOnlyTools must be a subset of allowedTools: " + tool);
            }
        }
        if (allowedTenants.isEmpty()) {
            throw new IllegalArgumentException("allowedTenants must explicitly name at least one tenant");
        }
        requireScopeValues(allowedTenants, "allowedTenants");
        requireScopeValues(allowedWorkspaces, "allowedWorkspaces");
        requireScopeValues(allowedAgents, "allowedAgents");
        requireScopeValues(allowedUsers, "allowedUsers");
        requireScopeValues(allowedRoles, "allowedRoles");
        requirePositive(connectTimeout, "connectTimeout");
        requirePositive(requestTimeout, "requestTimeout");
        if (maxResponseBytes < 1 || maxResponseBytes > ToolResult.MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException(
                "maxResponseBytes must be between 1 and " + ToolResult.MAX_CONTENT_LENGTH);
        }
        credentialHeader = credentialHeader == null ? null : credentialHeader.trim();
        if (credentialHeader != null) {
            if (credentialHeader.isEmpty()) {
                throw new IllegalArgumentException("credentialHeader must not be blank");
            }
            if (!HEADER_NAME.matcher(credentialHeader).matches()
                || RESERVED_HEADERS.contains(credentialHeader.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("credentialHeader is not an allowed header name");
            }
        }
    }

    /**
     * Compatibility constructor for servers that do not use delegated
     * per-user credentials.
     */
    public McpServerConfig(
        String name,
        URI endpoint,
        Map<String, String> headers,
        Set<String> allowedTools,
        Set<String> readOnlyTools,
        Set<String> allowedTenants,
        Set<String> allowedWorkspaces,
        Set<String> allowedAgents,
        Set<String> allowedUsers,
        Set<String> allowedRoles,
        Duration connectTimeout,
        Duration requestTimeout,
        int maxResponseBytes
    ) {
        this(name, endpoint, headers, allowedTools, readOnlyTools, allowedTenants,
            allowedWorkspaces, allowedAgents, allowedUsers, allowedRoles, connectTimeout,
            requestTimeout, maxResponseBytes, null);
    }

    private static Map<String, String> immutableHeaders(Map<String, String> values) {
        if (values == null) {
            return Map.of();
        }
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String headerName = entry.getKey();
            String headerValue = entry.getValue();
            if (headerName == null || !HEADER_NAME.matcher(headerName).matches()) {
                throw new IllegalArgumentException("Header name is not allowed");
            }
            String lower = headerName.toLowerCase(Locale.ROOT);
            if (RESERVED_HEADERS.contains(lower)) {
                throw new IllegalArgumentException("Header name is reserved for MCP transport: " + headerName);
            }
            if (headerValue == null || headerValue.isBlank()
                || headerValue.indexOf('\r') >= 0 || headerValue.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("Header value must be non-blank and single-line");
            }
            copy.put(headerName, headerValue);
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Set<String> immutableSet(Set<String> values) {
        return values == null
            ? Set.of()
            : Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }

    private static void requireScopeValues(Set<String> values, String field) {
        for (String value : values) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(field + " must not contain blank values");
            }
        }
    }

    private static void requirePositive(Duration duration, String field) {
        if (duration == null || duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }

    /**
     * Header values frequently contain credentials. Do not include them in log
     * messages or exception text.
     */
    @Override
    public String toString() {
        return "McpServerConfig[name=" + name + ", endpoint=" + endpoint + "]";
    }
}
