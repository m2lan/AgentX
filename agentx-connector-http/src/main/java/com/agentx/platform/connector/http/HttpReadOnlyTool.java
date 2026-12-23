package com.agentx.platform.connector.http;

import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One allowlisted HTTP GET tool.
 *
 * <p>The model supplies only validated schema arguments. Scheme, host, base
 * path, method, header names and header values are fixed by configuration.
 * Redirects are never followed. Responses are bounded by byte count and status
 * errors return only a status code to the model.</p>
 */
public final class HttpReadOnlyTool implements ReadOnlyTool {

    private static final Logger log = LoggerFactory.getLogger(HttpReadOnlyTool.class);
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_]*)}");
    private static final Pattern HEADER_NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");
    private static final Set<String> FORBIDDEN_HEADERS = Set.of(
        "host", "content-length", "transfer-encoding", "connection", "expect", "upgrade"
    );

    private final HttpReadOnlyToolConfig config;
    private final ToolDescriptor descriptor;
    private final Map<String, Object> properties;
    private final List<String> required;
    private final String originAndBasePath;
    private final HttpClient client;

    public HttpReadOnlyTool(HttpReadOnlyToolConfig config) {
        this.config = config;
        this.descriptor = new ToolDescriptor(config.name(), config.description(), config.inputSchema());
        this.properties = schemaProperties(config.inputSchema());
        this.required = requiredProperties(config.inputSchema());
        validateSchema();
        validateHeaders(config.headers());
        validatePathTemplate();

        String basePath = config.baseUri().getRawPath() == null ? "" : config.baseUri().getRawPath();
        while (basePath.endsWith("/")) {
            basePath = basePath.substring(0, basePath.length() - 1);
        }
        this.originAndBasePath = config.baseUri().getScheme() + "://"
            + config.baseUri().getRawAuthority() + basePath;
        this.client = HttpClient.newBuilder()
            .connectTimeout(config.connectTimeout())
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    @Override
    public ToolDescriptor descriptor() {
        return descriptor;
    }

    @Override
    public ToolResult invoke(ToolInvocation invocation) {
        if (!descriptor.name().equals(invocation.toolName())) {
            return ToolResult.failure("Tool name does not match the configured tool");
        }
        Map<String, Object> arguments = invocation.arguments();
        String invalid = validateArguments(arguments);
        if (invalid != null) {
            return ToolResult.failure(invalid);
        }
        URI target;
        try {
            target = buildUri(arguments);
        } catch (InvalidArgument e) {
            return ToolResult.failure(e.getMessage());
        } catch (IllegalArgumentException e) {
            return ToolResult.failure("Tool request could not be prepared");
        }
        String runId = invocation.context() == null ? "-" : invocation.context().runId();
        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(target)
                .timeout(config.requestTimeout())
                .GET();
            for (Map.Entry<String, String> header : config.headers().entrySet()) {
                builder.header(header.getKey(), header.getValue());
            }
            request = builder.build();
        } catch (IllegalArgumentException e) {
            log.warn("HTTP read-only tool {} could not build a request for run {} ({})",
                descriptor.name(), runId, e.getClass().getSimpleName());
            return ToolResult.failure("Tool request could not be prepared");
        }
        try {
            HttpResponse<InputStream> response = client.send(
                request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                int status = response.statusCode();
                if (status < 200 || status >= 300) {
                    return ToolResult.failure("HTTP tool returned status " + status);
                }
                byte[] bytes = body.readNBytes(config.maxResponseBytes() + 1);
                if (bytes.length > config.maxResponseBytes()) {
                    return ToolResult.failure("Tool response exceeded size limit");
                }
                return ToolResult.success(new String(bytes, StandardCharsets.UTF_8));
            }
        } catch (HttpTimeoutException e) {
            return ToolResult.failure("HTTP tool request timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResult.failure("HTTP tool request was interrupted");
        } catch (IOException e) {
            log.warn("HTTP read-only tool {} failed for run {} ({})",
                descriptor.name(), runId, e.getClass().getSimpleName());
            return ToolResult.failure("HTTP tool request failed");
        }
    }

    private String validateArguments(Map<String, Object> arguments) {
        for (String name : arguments.keySet()) {
            if (!properties.containsKey(name)) {
                return "Unknown tool argument";
            }
        }
        for (String name : required) {
            if (!arguments.containsKey(name) || arguments.get(name) == null) {
                return "Missing required argument: " + name;
            }
        }
        for (Map.Entry<String, Object> entry : arguments.entrySet()) {
            if (entry.getValue() != null && !matchesType(entry.getValue(), properties.get(entry.getKey()))) {
                return "Invalid argument: " + entry.getKey();
            }
        }
        return null;
    }

    private URI buildUri(Map<String, Object> arguments) {
        Matcher matcher = PLACEHOLDER.matcher(config.pathTemplate());
        StringBuilder renderedPath = new StringBuilder();
        int cursor = 0;
        while (matcher.find()) {
            renderedPath.append(config.pathTemplate(), cursor, matcher.start());
            String name = matcher.group(1);
            renderedPath.append(encodePathArgument(name, arguments.get(name)));
            cursor = matcher.end();
        }
        renderedPath.append(config.pathTemplate().substring(cursor));

        StringBuilder query = new StringBuilder();
        for (Map.Entry<String, String> mapping : config.queryParameters().entrySet()) {
            Object value = arguments.get(mapping.getValue());
            if (value == null) {
                continue;
            }
            if (query.length() == 0) {
                query.append('?');
            } else {
                query.append('&');
            }
            query.append(encode(mapping.getKey()))
                .append('=')
                .append(encode(String.valueOf(value)));
        }
        return URI.create(originAndBasePath + renderedPath + query);
    }

    private static String encodePathArgument(String name, Object value) {
        if (value == null) {
            throw new InvalidArgument("Missing required argument: " + name);
        }
        String text = String.valueOf(value);
        if (text.isEmpty()
            || ".".equals(text)
            || "..".equals(text)
            || text.indexOf('/') >= 0
            || text.indexOf('\\') >= 0
            || text.chars().anyMatch(Character::isISOControl)) {
            throw new InvalidArgument("Invalid path argument: " + name);
        }
        return encode(text);
    }

    private void validatePathTemplate() {
        String template = config.pathTemplate();
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder check = new StringBuilder();
        int cursor = 0;
        while (matcher.find()) {
            String name = matcher.group(1);
            if (!properties.containsKey(name)) {
                throw new IllegalArgumentException("Path placeholder is not declared in inputSchema: " + name);
            }
            if (!required.contains(name)) {
                throw new IllegalArgumentException("Path placeholder must be required: " + name);
            }
            if (!isScalarSchema(properties.get(name))) {
                throw new IllegalArgumentException("Path placeholder must be a scalar: " + name);
            }
            check.append(template, cursor, matcher.start()).append("x");
            cursor = matcher.end();
        }
        check.append(template.substring(cursor));
        if (check.indexOf("{") >= 0 || check.indexOf("}") >= 0) {
            throw new IllegalArgumentException("pathTemplate contains an invalid placeholder");
        }
        for (String segment : check.toString().split("/", -1)) {
            if (".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("pathTemplate must not contain dot segments");
            }
        }
        try {
            URI.create("http://example.invalid" + check);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("pathTemplate is not a valid relative URI path", e);
        }
    }

    private void validateSchema() {
        for (String name : required) {
            if (!properties.containsKey(name)) {
                throw new IllegalArgumentException("Required argument is not declared in properties: " + name);
            }
        }
        for (Map.Entry<String, String> query : config.queryParameters().entrySet()) {
            if (query.getKey() == null || query.getKey().isBlank()) {
                throw new IllegalArgumentException("queryParameters keys must not be blank");
            }
            if (!properties.containsKey(query.getValue())) {
                throw new IllegalArgumentException(
                    "queryParameters value is not declared in inputSchema: " + query.getValue());
            }
            if (!isScalarSchema(properties.get(query.getValue()))) {
                throw new IllegalArgumentException(
                    "queryParameters must reference scalar properties: " + query.getValue());
            }
        }
    }

    private static void validateHeaders(Map<String, String> headers) {
        for (Map.Entry<String, String> header : headers.entrySet()) {
            String name = header.getKey();
            String value = header.getValue();
            if (name == null
                || !HEADER_NAME.matcher(name).matches()
                || FORBIDDEN_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Header name is not allowed");
            }
            if (value == null || value.isBlank()
                || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("Header value must be non-blank and single-line");
            }
        }
    }

    private static Map<String, Object> schemaProperties(Map<String, Object> schema) {
        Object raw = schema.get("properties");
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("inputSchema.properties must be an object");
        }
        Map<String, Object> properties = new java.util.LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String name) || !(entry.getValue() instanceof Map<?, ?>)) {
                throw new IllegalArgumentException("inputSchema.properties entries must be object schemas");
            }
            properties.put(name, entry.getValue());
        }
        return Map.copyOf(properties);
    }

    private static List<String> requiredProperties(Map<String, Object> schema) {
        Object raw = schema.get("required");
        if (raw == null) {
            return List.of();
        }
        List<Object> values = arrayValues(raw);
        if (values == null) {
            throw new IllegalArgumentException("inputSchema.required must be an array");
        }
        List<String> required = new ArrayList<>();
        for (Object value : values) {
            if (!(value instanceof String name)) {
                throw new IllegalArgumentException("inputSchema.required entries must be strings");
            }
            required.add(name);
        }
        return List.copyOf(required);
    }

    private static boolean isScalarSchema(Object rawSchema) {
        if (!(rawSchema instanceof Map<?, ?> schema)) {
            return false;
        }
        Object type = schema.get("type");
        return "string".equals(type) || "number".equals(type)
            || "integer".equals(type) || "boolean".equals(type);
    }

    private static boolean matchesType(Object value, Object rawSchema) {
        if (!(rawSchema instanceof Map<?, ?> schema)) {
            return true;
        }
        Object type = schema.get("type");
        boolean matches = switch (type == null ? "" : String.valueOf(type)) {
            case "string" -> value instanceof String;
            case "boolean" -> value instanceof Boolean;
            case "integer" -> isInteger(value);
            case "number" -> value instanceof Number;
            case "array" -> value instanceof List<?>;
            case "object" -> value instanceof Map<?, ?>;
            case "" -> true;
            default -> false;
        };
        if (!matches) {
            return false;
        }
        Object allowed = schema.get("enum");
        List<Object> values = arrayValues(allowed);
        return values == null || values.contains(value);
    }

    /**
     * Spring Boot's generic Map binding represents nested arrays as maps with
     * numeric keys. Accept both that shape and ordinary Java lists so the same
     * configuration works from YAML, properties and direct tests.
     */
    private static List<Object> arrayValues(Object raw) {
        if (raw instanceof List<?> list) {
            return List.copyOf(list);
        }
        if (!(raw instanceof Map<?, ?> map)) {
            return null;
        }
        TreeMap<Integer, Object> indexed = new TreeMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            try {
                indexed.put(Integer.parseInt(String.valueOf(entry.getKey())), entry.getValue());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new ArrayList<>(indexed.values());
    }

    private static boolean isInteger(Object value) {
        if (!(value instanceof Number number)) {
            return false;
        }
        try {
            return new BigDecimal(number.toString()).stripTrailingZeros().scale() <= 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static final class InvalidArgument extends RuntimeException {

        private InvalidArgument(String message) {
            super(message);
        }
    }
}
