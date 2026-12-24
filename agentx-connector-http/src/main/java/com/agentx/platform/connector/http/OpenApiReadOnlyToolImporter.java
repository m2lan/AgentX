package com.agentx.platform.connector.http;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts explicitly allowed GET operations from an OpenAPI 3.0/3.1 JSON
 * document into the same {@link HttpReadOnlyToolConfig} used by manually
 * configured HTTP tools.
 *
 * <p>This is deliberately an allowlist importer, not a generic spec compiler:
 * only operation ids named by the administrator are considered, only GET is
 * accepted, only path and query parameters with scalar schemas are mapped, and
 * headers/authorization/timeouts/scopes come from the import options rather
 * than from the document. External or unresolved {@code $ref}s and unsupported
 * parameter locations fail closed instead of being silently ignored.</p>
 */
public final class OpenApiReadOnlyToolImporter {

    private static final List<String> METHODS = List.of(
        "get", "put", "post", "delete", "options", "head", "patch", "trace");
    private static final Set<String> SCALAR_TYPES =
        Set.of("string", "number", "integer", "boolean");
    private static final Pattern TOOL_NAME = Pattern.compile("[a-zA-Z][a-zA-Z0-9_-]{0,63}");
    private static final int MAX_DESCRIPTION_LENGTH = 2_000;

    private OpenApiReadOnlyToolImporter() {
    }

    public static List<HttpReadOnlyToolConfig> importTools(
        Map<String, Object> document,
        OpenApiReadOnlyImport options
    ) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(options, "options");
        String source = options.source() == null || options.source().isBlank()
            ? "OpenAPI" : options.source();
        Object version = document.get("openapi");
        if (!(version instanceof String value)
            || !(value.startsWith("3.0") || value.startsWith("3.1"))) {
            throw error(source, "openapi version must be 3.0.x or 3.1.x");
        }
        Map<String, Object> paths = asMap(document.get("paths"), "paths", source);
        Map<String, Operation> operations = new LinkedHashMap<>();
        Set<String> duplicateIds = new HashSet<>();
        for (Map.Entry<String, Object> entry : paths.entrySet()) {
            String path = entry.getKey();
            if (!path.startsWith("/")) {
                throw error(source, "paths keys must begin with '/'");
            }
            Map<String, Object> pathItem =
                asMap(entry.getValue(), "path item '" + path + "'", source);
            if (pathItem.containsKey("$ref")) {
                throw error(source, "path item $ref is not supported: " + path);
            }
            for (String method : METHODS) {
                Object rawOperation = pathItem.get(method);
                if (rawOperation == null) {
                    continue;
                }
                Map<String, Object> operation = asMap(
                    rawOperation, "operation '" + method + " " + path + "'", source);
                String operationId = text(operation.get("operationId"));
                if (operationId == null || operationId.isBlank()) {
                    continue;
                }
                Operation found = new Operation(method, path, pathItem, operation);
                if (operations.putIfAbsent(operationId, found) != null) {
                    duplicateIds.add(operationId);
                }
            }
        }
        if (options.allowedOperationIds().isEmpty()) {
            throw error(source,
                "allowedOperationIds must explicitly name at least one operationId");
        }
        URI baseUri = baseUri(document, options.baseUriOverride(), source);
        List<HttpReadOnlyToolConfig> tools = new ArrayList<>();
        for (String operationId : options.allowedOperationIds()) {
            if (operationId == null || operationId.isBlank()) {
                throw error(source, "allowedOperationIds must not contain blank values");
            }
            if (duplicateIds.contains(operationId)) {
                throw error(source, "operationId is not unique in paths: " + operationId);
            }
            Operation operation = operations.get(operationId);
            if (operation == null) {
                throw error(source, "allowed operationId not found: " + operationId);
            }
            if (!"get".equals(operation.method())) {
                throw error(source, "only GET operations can be imported as read-only tools: "
                    + operationId + " (" + operation.method().toUpperCase(Locale.ROOT) + ")");
            }
            if (!TOOL_NAME.matcher(operationId).matches()) {
                throw error(source, "operationId is not a valid tool name: " + operationId
                    + " (start with a letter, then up to 63 letters, digits, '_' or '-')");
            }
            tools.add(toConfig(operation, operationId, document, baseUri, options, source));
        }
        return List.copyOf(tools);
    }

    private static HttpReadOnlyToolConfig toConfig(
        Operation operation,
        String toolName,
        Map<String, Object> document,
        URI baseUri,
        OpenApiReadOnlyImport options,
        String source
    ) {
        Map<String, Object> operationNode = operation.operation();
        if (operationNode.get("requestBody") != null) {
            throw error(source, "operation '" + toolName
                + "' declares requestBody; only parameter-only GET operations are supported");
        }
        rejectServerOverrides(operation, toolName, source);
        Map<String, Map<String, Object>> parameters = new LinkedHashMap<>();
        addParameters(document, operation.pathItem().get("parameters"), parameters, source, toolName);
        addParameters(document, operationNode.get("parameters"), parameters, source, toolName);

        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        Map<String, String> query = new LinkedHashMap<>();
        Set<String> pathNames = new HashSet<>();
        for (Map<String, Object> parameter : parameters.values()) {
            String in = text(parameter.get("in"));
            String name = text(parameter.get("name"));
            if (!"path".equals(in) && !"query".equals(in)) {
                throw error(source, "operation '" + toolName + "' has parameter '" + name
                    + "' in unsupported location '" + in + "'; only path and query are supported");
            }
            if (parameter.containsKey("content")) {
                throw error(source, "operation '" + toolName + "' parameter '" + name
                    + "' uses content; an explicit schema is required");
            }
            validateSerialization(parameter, in, name, toolName, source);
            if (!(parameter.get("schema") instanceof Map<?, ?>)) {
                throw error(source, "operation '" + toolName + "' parameter '" + name
                    + "' must define an object schema");
            }
            Map<String, Object> schema = resolveObject(
                document, parameter.get("schema"),
                "schema of parameter '" + name + "'", source);
            Object type = schema.get("type");
            if (!(type instanceof String scalar) || !SCALAR_TYPES.contains(scalar)) {
                throw error(source, "operation '" + toolName + "' parameter '" + name
                    + "' must use scalar type string, number, integer or boolean");
            }
            if (properties.containsKey(name)) {
                throw error(source, "operation '" + toolName
                    + "' reuses parameter name '" + name + "' across path/query");
            }
            properties.put(name, schema);
            boolean parameterRequired = Boolean.TRUE.equals(parameter.get("required"));
            if ("path".equals(in)) {
                if (!parameterRequired) {
                    throw error(source, "operation '" + toolName + "' path parameter '"
                        + name + "' must be required");
                }
                pathNames.add(name);
                required.add(name);
            } else {
                query.put(name, name);
                if (parameterRequired) {
                    required.add(name);
                }
            }
        }

        Set<String> placeholders = new HashSet<>();
        Matcher matcher = HttpToolSupport.PLACEHOLDER.matcher(operation.path());
        while (matcher.find()) {
            placeholders.add(matcher.group(1));
        }
        if (!placeholders.equals(pathNames)) {
            throw error(source, "operation '" + toolName
                + "' path placeholders must exactly match declared path parameters");
        }

        Map<String, Object> inputSchema = new LinkedHashMap<>();
        inputSchema.put("type", "object");
        inputSchema.put("properties", properties);
        if (!required.isEmpty()) {
            inputSchema.put("required", List.copyOf(required));
        }
        Map<String, Object> schemaProperties = HttpToolSupport.schemaProperties(inputSchema);
        List<String> requiredProperties = HttpToolSupport.requiredProperties(inputSchema);
        HttpToolSupport.validateSchemaBasics(schemaProperties, requiredProperties);
        HttpToolSupport.validateQueryParameters(query, schemaProperties);
        HttpToolSupport.validatePathTemplate(operation.path(), schemaProperties, requiredProperties);

        return new HttpReadOnlyToolConfig(
            toolName,
            description(operationNode, toolName),
            baseUri,
            operation.path(),
            inputSchema,
            query,
            options.headers(),
            options.credentialHeader(),
            options.allowedTenants(),
            options.allowedWorkspaces(),
            options.allowedAgents(),
            options.allowedUsers(),
            options.connectTimeout(),
            options.requestTimeout(),
            options.maxResponseBytes(),
            options.allowedRoles()
        );
    }

    private static void addParameters(
        Map<String, Object> document,
        Object rawParameters,
        Map<String, Map<String, Object>> target,
        String source,
        String toolName
    ) {
        if (rawParameters == null) {
            return;
        }
        if (!(rawParameters instanceof List<?> parameters)) {
            throw error(source, "operation '" + toolName + "' parameters must be an array");
        }
        Set<String> levelKeys = new HashSet<>();
        for (Object item : parameters) {
            Map<String, Object> parameter = resolveObject(
                document, item, "parameter of operation '" + toolName + "'", source);
            String name = text(parameter.get("name"));
            String in = text(parameter.get("in"));
            if (name == null || name.isBlank() || in == null || in.isBlank()) {
                throw error(source, "operation '" + toolName
                    + "' parameter must have a non-blank name and in");
            }
            String key = in + ":" + name;
            if (!levelKeys.add(key)) {
                throw error(source, "operation '" + toolName + "' has duplicate parameter '"
                    + name + "' in " + in);
            }
            target.put(key, parameter);
        }
    }

    private static void validateSerialization(
        Map<String, Object> parameter,
        String in,
        String name,
        String toolName,
        String source
    ) {
        Object style = parameter.get("style");
        if (style != null) {
            String expected = "path".equals(in) ? "simple" : "form";
            if (!expected.equals(text(style))) {
                throw error(source, "operation '" + toolName + "' parameter '" + name
                    + "' uses unsupported style; expected " + expected);
            }
        }
        if (Boolean.TRUE.equals(parameter.get("allowReserved"))) {
            throw error(source, "operation '" + toolName + "' parameter '" + name
                + "' uses allowReserved, which is not supported");
        }
    }

    private static void rejectServerOverrides(Operation operation, String toolName, String source) {
        if (hasNonEmptyList(operation.operation().get("servers"))
            || hasNonEmptyList(operation.pathItem().get("servers"))) {
            throw error(source, "operation '" + toolName
                + "' declares operation/path-level servers; configure a base-url override instead");
        }
    }

    private static boolean hasNonEmptyList(Object raw) {
        return raw instanceof List<?> list && !list.isEmpty();
    }

    private static URI baseUri(
        Map<String, Object> document,
        URI override,
        String source
    ) {
        if (override != null) {
            return override;
        }
        Object rawServers = document.get("servers");
        if (!(rawServers instanceof List<?> servers) || servers.isEmpty()) {
            throw error(source, "no servers[0].url; configure base-url or declare an http(s) server URL");
        }
        Map<String, Object> server = asMap(servers.get(0), "servers[0]", source);
        String url = text(server.get("url"));
        if (url == null || url.isBlank()) {
            throw error(source, "servers[0].url must be a non-blank string");
        }
        if (url.indexOf('{') >= 0 || url.indexOf('}') >= 0) {
            throw error(source, "server URL variables are not supported; configure a concrete base-url");
        }
        try {
            return URI.create(url.trim());
        } catch (IllegalArgumentException exception) {
            throw error(source, "servers[0].url is not a valid URI");
        }
    }

    private static String description(Map<String, Object> operation, String toolName) {
        String summary = text(operation.get("summary"));
        String details = text(operation.get("description"));
        StringBuilder description = new StringBuilder();
        if (summary != null && !summary.isBlank()) {
            description.append(summary.strip());
        }
        if (details != null && !details.isBlank()) {
            if (description.length() > 0) {
                description.append('\n');
            }
            description.append(details.strip());
        }
        if (description.length() == 0) {
            description.append("OpenAPI operation ").append(toolName);
        }
        if (description.length() > MAX_DESCRIPTION_LENGTH) {
            return description.substring(0, MAX_DESCRIPTION_LENGTH - 3) + "...";
        }
        return description.toString();
    }

    private static Map<String, Object> resolveObject(
        Map<String, Object> document,
        Object raw,
        String what,
        String source
    ) {
        Object current = raw;
        Set<String> visited = new HashSet<>();
        while (true) {
            if (!(current instanceof Map<?, ?> rawMap)) {
                throw error(source, what + " must be an object");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) rawMap;
            Object reference = map.get("$ref");
            if (reference == null) {
                return map;
            }
            if (!(reference instanceof String ref) || !ref.startsWith("#/")) {
                throw error(source, what
                    + " uses an external or invalid $ref; only internal $ref values are supported");
            }
            if (!visited.add(ref)) {
                throw error(source, what + " has a circular $ref");
            }
            current = pointer(document, ref);
            if (current == null) {
                throw error(source, what + " has an unresolved $ref: " + ref);
            }
        }
    }

    private static Object pointer(Map<String, Object> document, String ref) {
        String path = ref.substring(2);
        if (path.isEmpty()) {
            return document;
        }
        Object current = document;
        for (String token : path.split("/", -1)) {
            String decoded = token.replace("~1", "/").replace("~0", "~");
            if (current instanceof Map<?, ?> map) {
                current = map.get(decoded);
            } else if (current instanceof List<?> list) {
                try {
                    int index = Integer.parseInt(decoded);
                    if (index < 0 || index >= list.size()) {
                        return null;
                    }
                    current = list.get(index);
                } catch (NumberFormatException exception) {
                    return null;
                }
            } else {
                return null;
            }
            if (current == null) {
                return null;
            }
        }
        return current;
    }

    private static Map<String, Object> asMap(Object raw, String what, String source) {
        if (!(raw instanceof Map<?, ?>)) {
            throw error(source, what + " must be an object");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) raw;
        return map;
    }

    private static String text(Object value) {
        return value instanceof String text ? text : null;
    }

    private static IllegalArgumentException error(String source, String message) {
        return new IllegalArgumentException("OpenAPI source '" + source + "': " + message);
    }

    private record Operation(
        String method,
        String path,
        Map<String, Object> pathItem,
        Map<String, Object> operation
    ) {
    }
}
