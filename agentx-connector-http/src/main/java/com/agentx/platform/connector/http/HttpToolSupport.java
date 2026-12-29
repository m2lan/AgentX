package com.agentx.platform.connector.http;

import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import com.agentx.platform.core.tool.ToolFailureKind;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import org.slf4j.Logger;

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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared schema validation, fixed-origin URI rendering and bounded HTTP
 * execution for configuration-driven HTTP tools. Model arguments can never
 * supply headers, scheme, host or HTTP method.
 */
final class HttpToolSupport {

    static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_]*)}");
    static final Pattern HEADER_NAME = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");
    static final Pattern SAFE_IDEMPOTENCY = Pattern.compile("^[A-Za-z0-9._:-]{1,128}$");
    static final Set<String> FORBIDDEN_HEADERS = Set.of(
        "host", "content-length", "transfer-encoding", "connection", "expect", "upgrade", "content-type"
    );

    private HttpToolSupport() {
    }

    static String originAndBasePath(URI baseUri) {
        String basePath = baseUri.getRawPath() == null ? "" : baseUri.getRawPath();
        while (basePath.endsWith("/")) {
            basePath = basePath.substring(0, basePath.length() - 1);
        }
        return baseUri.getScheme() + "://" + baseUri.getRawAuthority() + basePath;
    }

    static void validateBaseUri(URI baseUri) {
        if (baseUri == null
            || !baseUri.isAbsolute()
            || (!"http".equalsIgnoreCase(baseUri.getScheme())
                && !"https".equalsIgnoreCase(baseUri.getScheme()))
            || baseUri.getHost() == null
            || baseUri.getRawUserInfo() != null
            || baseUri.getRawQuery() != null
            || baseUri.getRawFragment() != null) {
            throw new IllegalArgumentException(
                "baseUri must be an absolute http(s) origin/path without credentials, query or fragment");
        }
    }

    static void validatePathTemplateSyntax(String pathTemplate) {
        if (pathTemplate == null
            || !pathTemplate.startsWith("/")
            || pathTemplate.contains("?")
            || pathTemplate.contains("#")
            || pathTemplate.contains("\\")
            || pathTemplate.contains("://")) {
            throw new IllegalArgumentException("pathTemplate must be a relative path beginning with '/'");
        }
    }

    static Map<String, Object> schemaProperties(Map<String, Object> schema) {
        Object raw = schema == null ? null : schema.get("properties");
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("inputSchema.properties must be an object");
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String name) || !(entry.getValue() instanceof Map<?, ?>)) {
                throw new IllegalArgumentException("inputSchema.properties entries must be object schemas");
            }
            properties.put(name, entry.getValue());
        }
        return Map.copyOf(properties);
    }

    static List<String> requiredProperties(Map<String, Object> schema) {
        Object raw = schema == null ? null : schema.get("required");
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

    static void validateSchemaBasics(Map<String, Object> properties, List<String> required) {
        for (String name : required) {
            if (!properties.containsKey(name)) {
                throw new IllegalArgumentException("Required argument is not declared in properties: " + name);
            }
        }
    }

    static void validateQueryParameters(
        Map<String, String> queryParameters,
        Map<String, Object> properties
    ) {
        for (Map.Entry<String, String> query : queryParameters.entrySet()) {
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

    static void validatePathTemplate(
        String template,
        Map<String, Object> properties,
        List<String> required
    ) {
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

    static void validateHeaders(Map<String, String> headers, Set<String> extraForbidden) {
        for (Map.Entry<String, String> header : headers.entrySet()) {
            String name = header.getKey();
            String value = header.getValue();
            if (name == null
                || !HEADER_NAME.matcher(name).matches()
                || FORBIDDEN_HEADERS.contains(name.toLowerCase(Locale.ROOT))
                || (extraForbidden != null && extraForbidden.stream()
                    .anyMatch(f -> f.equalsIgnoreCase(name)))) {
                throw new IllegalArgumentException("Header name is not allowed");
            }
            if (value == null || value.isBlank()
                || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("Header value must be non-blank and single-line");
            }
        }
    }

    static void validateHeaderName(String name) {
        if (name == null || !HEADER_NAME.matcher(name).matches()
            || FORBIDDEN_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Idempotency header name is not allowed");
        }
    }

    static void validateCredentialHeader(String name) {
        if (name == null || !HEADER_NAME.matcher(name).matches()
            || FORBIDDEN_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("credential-header is not an allowed header name");
        }
    }

    /**
     * Resolves the per-caller credential without ever logging the credential,
     * the provider exception message or the model arguments. A missing context
     * or an absent/failed lookup returns {@code null}; callers must then fail
     * the tool call without contacting the upstream system.
     */
    static DelegatedCredential resolveCredential(
        DelegatedCredentialProvider provider,
        ToolInvocationContext context,
        Logger log,
        String logLabel,
        String toolName,
        String runId
    ) {
        if (provider == null || context == null) {
            return null;
        }
        try {
            return provider.credentialFor(context, toolName).orElse(null);
        } catch (RuntimeException e) {
            log.warn("{} {} could not resolve a delegated credential for run {} ({})",
                logLabel, toolName, runId, e.getClass().getSimpleName());
            return null;
        }
    }

    static String validateArguments(
        Map<String, Object> arguments,
        Map<String, Object> properties,
        List<String> required
    ) {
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

    static URI buildUri(
        String originAndBasePath,
        String pathTemplate,
        Map<String, String> queryParameters,
        Map<String, Object> arguments
    ) {
        Matcher matcher = PLACEHOLDER.matcher(pathTemplate);
        StringBuilder renderedPath = new StringBuilder();
        int cursor = 0;
        while (matcher.find()) {
            renderedPath.append(pathTemplate, cursor, matcher.start());
            String name = matcher.group(1);
            renderedPath.append(encodePathArgument(name, arguments.get(name)));
            cursor = matcher.end();
        }
        renderedPath.append(pathTemplate.substring(cursor));

        StringBuilder query = new StringBuilder();
        for (Map.Entry<String, String> mapping : queryParameters.entrySet()) {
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

    static String idempotencyValue(
        String platformKey,
        String runId,
        String toolName,
        String callId
    ) {
        if (platformKey != null && SAFE_IDEMPOTENCY.matcher(platformKey).matches()) {
            return platformKey;
        }
        String seed = String.valueOf(runId) + "|" + toolName + "|" + String.valueOf(callId);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(seed.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return "axw-" + hex;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Executes a pre-built HTTP request without following redirects, with a
     * bounded response and safe failure strings. Cancelling or interrupting the
     * calling thread cancels the underlying JDK HTTP exchange.
     */
    static ToolResult execute(
        HttpClient client,
        HttpRequest request,
        Duration requestTimeout,
        int maxResponseBytes,
        Logger log,
        String logLabel,
        String toolName,
        String runId
    ) {
        CompletableFuture<HttpResponse<InputStream>> future = client.sendAsync(
            request, HttpResponse.BodyHandlers.ofInputStream());
        try {
            HttpResponse<InputStream> response = future.get(
                requestTimeout.toMillis(), TimeUnit.MILLISECONDS);
            try (InputStream body = response.body()) {
                int status = response.statusCode();
                if (status < 200 || status >= 300) {
                    return ToolResult.failure("HTTP tool returned status " + status);
                }
                byte[] bytes = body.readNBytes(maxResponseBytes + 1);
                if (bytes.length > maxResponseBytes) {
                    return ToolResult.unknownOutcome(
                        ToolFailureKind.INVALID_RESPONSE, "Tool response exceeded size limit");
                }
                return ToolResult.success(new String(bytes, StandardCharsets.UTF_8));
            }
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return ToolResult.unknownOutcome(
                ToolFailureKind.INTERRUPTED, "Tool request was interrupted");
        } catch (TimeoutException e) {
            future.cancel(true);
            return ToolResult.unknownOutcome(
                ToolFailureKind.TIMEOUT, "HTTP tool request timed out");
        } catch (ExecutionException e) {
            Throwable cause = unwrap(e);
            if (cause instanceof HttpTimeoutException) {
                return ToolResult.unknownOutcome(
                    ToolFailureKind.TIMEOUT, "HTTP tool request timed out");
            }
            log.warn("{} {} failed for run {} ({})",
                logLabel, toolName, runId, cause.getClass().getSimpleName());
            return ToolResult.unknownOutcome(
                ToolFailureKind.CONNECTION_ERROR, "HTTP tool request failed");
        } catch (IOException e) {
            log.warn("{} {} failed for run {} ({})",
                logLabel, toolName, runId, e.getClass().getSimpleName());
            return ToolResult.unknownOutcome(
                ToolFailureKind.CONNECTION_ERROR, "HTTP tool request failed");
        } catch (RuntimeException e) {
            future.cancel(true);
            log.warn("{} {} failed for run {} ({})",
                logLabel, toolName, runId, e.getClass().getSimpleName());
            return ToolResult.unknownOutcome(
                ToolFailureKind.EXECUTION_ERROR, "HTTP tool request failed");
        }
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable current = failure;
        while (current.getCause() != null
            && !(current instanceof HttpTimeoutException)
            && (current instanceof ExecutionException || current.getCause() instanceof HttpTimeoutException)) {
            current = current.getCause();
        }
        return current;
    }

    private static String encodePathArgument(String name, Object value) {
        if (value == null) {
            throw new InvalidArgumentException("Missing required argument: " + name);
        }
        String text = String.valueOf(value);
        if (text.isEmpty()
            || ".".equals(text)
            || "..".equals(text)
            || text.indexOf('/') >= 0
            || text.indexOf('\\') >= 0
            || text.chars().anyMatch(Character::isISOControl)) {
            throw new InvalidArgumentException("Invalid path argument: " + name);
        }
        return encode(text);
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

    static List<Object> arrayValues(Object raw) {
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

    static final class InvalidArgumentException extends IllegalArgumentException {

        InvalidArgumentException(String message) {
            super(message);
        }
    }
}
