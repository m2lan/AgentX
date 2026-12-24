package com.agentx.platform.connector.http;

import com.agentx.platform.core.tool.ToolResult;

import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Explicit configuration for one HTTP write capability (POST/PUT/PATCH/DELETE).
 * Completely separate from {@link HttpReadOnlyToolConfig}: a GET config cannot
 * be switched to a write method by flipping a field.
 *
 * <p>Only arguments listed in {@code queryParameters}, required path
 * placeholders or {@code bodyParameters} influence the upstream request, and
 * {@code bodyParameters} maps upstream JSON field name to declared input
 * property. {@code idempotencyHeader} is sent with the platform approval id.</p>
 *
 * <p>{@code credentialHeader} is the single header whose value is resolved per
 * invocation from a host {@code DelegatedCredentialProvider}. It must not
 * collide with static headers or the idempotency header.</p>
 */
public record HttpWriteToolConfig(
    String name,
    String description,
    String method,
    URI baseUri,
    String pathTemplate,
    Map<String, Object> inputSchema,
    Map<String, String> queryParameters,
    Map<String, String> bodyParameters,
    Map<String, String> headers,
    String idempotencyHeader,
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

    private static final Set<String> ALLOWED_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    public HttpWriteToolConfig {
        method = method == null ? "" : method.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_METHODS.contains(method)) {
            throw new IllegalArgumentException("method must be one of POST, PUT, PATCH, DELETE");
        }
        Objects.requireNonNull(baseUri, "baseUri");
        HttpToolSupport.validateBaseUri(baseUri);
        HttpToolSupport.validatePathTemplateSyntax(pathTemplate);
        inputSchema = inputSchema == null ? Map.of() : immutable(inputSchema);
        queryParameters = queryParameters == null ? Map.of() : immutableStringMap(queryParameters);
        bodyParameters = bodyParameters == null ? Map.of() : immutableStringMap(bodyParameters);
        headers = headers == null ? Map.of() : immutableStringMap(headers);
        idempotencyHeader = idempotencyHeader == null ? "Idempotency-Key" : idempotencyHeader.trim();
        HttpToolSupport.validateHeaderName(idempotencyHeader);
        credentialHeader = credentialHeader == null ? null : credentialHeader.trim();
        if (credentialHeader != null) {
            if (credentialHeader.isEmpty()) {
                throw new IllegalArgumentException("credentialHeader must not be blank");
            }
            HttpToolSupport.validateCredentialHeader(credentialHeader);
            if (credentialHeader.equalsIgnoreCase(idempotencyHeader)) {
                throw new IllegalArgumentException(
                    "credentialHeader must not also be the idempotency header");
            }
        }
        boolean sendsBody = !"DELETE".equals(method);
        if (!sendsBody && !bodyParameters.isEmpty()) {
            throw new IllegalArgumentException("DELETE tools must not declare bodyParameters");
        }
        if (sendsBody && bodyParameters.isEmpty()) {
            throw new IllegalArgumentException("bodyParameters must not be empty for POST/PUT/PATCH");
        }
        for (Map.Entry<String, String> bodyEntry : bodyParameters.entrySet()) {
            if (bodyEntry.getKey() == null || bodyEntry.getKey().isBlank()
                || bodyEntry.getKey().indexOf('\r') >= 0 || bodyEntry.getKey().indexOf('\n') >= 0) {
                throw new IllegalArgumentException("bodyParameters keys must be non-blank field names");
            }
        }
        for (String headerName : headers.keySet()) {
            if (headerName != null && headerName.equalsIgnoreCase(idempotencyHeader)) {
                throw new IllegalArgumentException(
                    "idempotencyHeader must not also be configured as a static header");
            }
            if (credentialHeader != null && headerName != null
                && headerName.equalsIgnoreCase(credentialHeader)) {
                throw new IllegalArgumentException(
                    "credentialHeader must not also be configured as a static header");
            }
        }
        HttpToolSupport.validateHeaders(headers, null);
        Map<String, Object> schemaProperties = HttpToolSupport.schemaProperties(inputSchema);
        List<String> required = HttpToolSupport.requiredProperties(inputSchema);
        HttpToolSupport.validateSchemaBasics(schemaProperties, required);
        HttpToolSupport.validateQueryParameters(queryParameters, schemaProperties);
        HttpToolSupport.validatePathTemplate(pathTemplate, schemaProperties, required);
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
    public HttpWriteToolConfig(
        String name,
        String description,
        String method,
        URI baseUri,
        String pathTemplate,
        Map<String, Object> inputSchema,
        Map<String, String> queryParameters,
        Map<String, String> bodyParameters,
        Map<String, String> headers,
        String idempotencyHeader,
        Set<String> allowedTenants,
        Set<String> allowedWorkspaces,
        Set<String> allowedAgents,
        Set<String> allowedUsers,
        Duration connectTimeout,
        Duration requestTimeout,
        int maxResponseBytes
    ) {
        this(
            name, description, method, baseUri, pathTemplate, inputSchema, queryParameters,
            bodyParameters, headers, idempotencyHeader, null,
            allowedTenants, allowedWorkspaces, allowedAgents, allowedUsers,
            connectTimeout, requestTimeout, maxResponseBytes, Set.of());
    }

    /**
     * Compatibility constructor for callers that do not restrict tool access
     * by the run's role snapshot.
     */
    public HttpWriteToolConfig(
        String name,
        String description,
        String method,
        URI baseUri,
        String pathTemplate,
        Map<String, Object> inputSchema,
        Map<String, String> queryParameters,
        Map<String, String> bodyParameters,
        Map<String, String> headers,
        String idempotencyHeader,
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
            name, description, method, baseUri, pathTemplate, inputSchema, queryParameters,
            bodyParameters, headers, idempotencyHeader, credentialHeader,
            allowedTenants, allowedWorkspaces, allowedAgents, allowedUsers,
            connectTimeout, requestTimeout, maxResponseBytes, Set.of());
    }

    public boolean hasRequestBody() {
        return !"DELETE".equals(method);
    }

    /**
     * Header values frequently contain credentials. Do not include them in log
     * messages or exception text.
     */
    @Override
    public String toString() {
        return "HttpWriteToolConfig[name=" + name + ", method=" + method + ", baseUri=" + baseUri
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
