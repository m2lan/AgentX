package com.agentx.platform.connector.mcp;

import com.agentx.platform.core.tool.DelegatedCredential;
import com.agentx.platform.core.tool.ToolFailureKind;
import com.agentx.platform.core.tool.ToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Minimal synchronous MCP client for an administrator-configured Streamable
 * HTTP endpoint. It performs the initialize handshake, bounded tools/list
 * pagination and tools/call without exposing protocol internals to the core.
 *
 * <p>Only the explicitly configured endpoint is contacted. Redirects are
 * never followed, response bytes are bounded, and server-provided error
 * messages are not copied into model-visible failures or logs.</p>
 */
public final class McpClient {

    private static final Logger log = LoggerFactory.getLogger(McpClient.class);
    private static final String CLIENT_PROTOCOL_VERSION = "2025-06-18";
    private static final Set<String> SUPPORTED_PROTOCOL_VERSIONS =
        Set.of("2025-06-18", "2025-03-26");
    private static final String CLIENT_NAME = "agentx-platform";
    private static final String CLIENT_VERSION = "0.25.0";
    private static final int MAX_TOOL_PAGES = 100;
    private static final int MAX_CURSOR_LENGTH = 1_024;
    private static final int MAX_SESSION_ID_LENGTH = 256;

    private final McpServerConfig config;
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http;
    private final AtomicLong requestIds = new AtomicLong();
    private volatile String protocolVersion;
    private volatile String sessionId;

    public McpClient(McpServerConfig config) {
        this.config = Objects.requireNonNull(config, "config");
        this.http = HttpClient.newBuilder()
            .connectTimeout(config.connectTimeout())
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    /**
     * Performs the initialize handshake once. A server-prefixed session id is
     * kept for subsequent requests; a server that does not use sessions works
     * without one.
     */
    public synchronized void initialize() {
        if (protocolVersion != null) {
            return;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", CLIENT_PROTOCOL_VERSION);
        params.put("capabilities", Map.of());
        params.put("clientInfo", Map.of("name", CLIENT_NAME, "version", CLIENT_VERSION));
        RpcResponse response = sendRequest("initialize", params);
        Object rawVersion = response.result().get("protocolVersion");
        if (!(rawVersion instanceof String version)
            || !SUPPORTED_PROTOCOL_VERSIONS.contains(version)) {
            throw new McpException("MCP server '" + config.name()
                + "' returned an unsupported protocol version");
        }
        protocolVersion = version;
        sendNotification("notifications/initialized");
    }

    /**
     * Reads every page of {@code tools/list}. The returned order is the
     * server's order; parsing and platform-name validation of the allowed
     * subset happens in {@link McpConnector}.
     */
    public List<McpToolInfo> listTools() {
        if (protocolVersion == null) {
            throw new IllegalStateException("MCP client is not initialized");
        }
        List<McpToolInfo> tools = new ArrayList<>();
        Set<String> names = new HashSet<>();
        Set<String> cursors = new HashSet<>();
        String cursor = null;
        for (int page = 0; page < MAX_TOOL_PAGES; page++) {
            Map<String, Object> params = new LinkedHashMap<>();
            if (cursor != null) {
                params.put("cursor", cursor);
            }
            RpcResponse response = sendRequest("tools/list", params);
            Object rawTools = response.result().get("tools");
            if (!(rawTools instanceof List<?> toolList)) {
                throw invalid("tools/list result must contain a tools array");
            }
            for (Object rawTool : toolList) {
                if (!(rawTool instanceof Map<?, ?> toolMap)) {
                    throw invalid("tools/list entries must be objects");
                }
                Map<String, Object> tool = castMap(toolMap);
                Object rawName = tool.get("name");
                if (!(rawName instanceof String name) || name.isBlank()) {
                    throw invalid("tools/list entries must have a tool name");
                }
                if (!names.add(name)) {
                    throw invalid("tools/list returned duplicate tool name: " + name);
                }
                Object rawSchema = tool.get("inputSchema");
                if (!(rawSchema instanceof Map<?, ?> schema)) {
                    throw invalid("tool '" + name + "' must declare an inputSchema object");
                }
                String description = tool.get("description") instanceof String text ? text : null;
                tools.add(new McpToolInfo(name, description, castMap(schema)));
            }
            Object rawNext = response.result().get("nextCursor");
            if (rawNext == null) {
                break;
            }
            if (!(rawNext instanceof String next) || next.isBlank()
                || next.length() > MAX_CURSOR_LENGTH) {
                throw invalid("tools/list nextCursor is not a valid cursor");
            }
            if (!cursors.add(next)) {
                throw invalid("tools/list returned a repeated nextCursor");
            }
            cursor = next;
            if (page == MAX_TOOL_PAGES - 1) {
                throw invalid("tools/list exceeded the page limit");
            }
        }
        return List.copyOf(tools);
    }

    /**
     * Calls one tool. Protocol, transport and server-side tool errors all map
     * to a stable model-visible failure without echoing upstream error text.
     * Approval is enforced by the platform's WriteTool path, not here.
     */
    public ToolResult callTool(
        String toolName,
        Map<String, Object> arguments,
        String idempotencyKey
    ) {
        return callTool(toolName, arguments, idempotencyKey, null);
    }

    /**
     * Calls one tool, optionally replacing the configured credential header
     * with a host-resolved per-invocation credential. When the server config
     * declares a credential header, a missing or malformed credential fails
     * before any upstream request; the static header value is never used as a
     * fallback for tools/call.
     */
    public ToolResult callTool(
        String toolName,
        Map<String, Object> arguments,
        String idempotencyKey,
        String delegatedCredential
    ) {
        if (protocolVersion == null) {
            return ToolResult.failure("MCP client is not initialized");
        }
        if (toolName == null || toolName.isBlank()) {
            return ToolResult.failure("MCP tool name is required");
        }
        if (config.credentialHeader() != null) {
            if (delegatedCredential == null || !isValidCredential(delegatedCredential)) {
                return ToolResult.failure("No delegated credential available");
            }
        } else {
            delegatedCredential = null;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", toolName);
        params.put("arguments", arguments == null ? Map.of() : arguments);
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            // MCP reserves _meta for namespaced extensions; the approval id is
            // an opaque platform key, never model input. The server must still
            // implement its own deduplication semantics.
            params.put("_meta", Map.of("agentx/idempotencyKey", idempotencyKey));
        }
        try {
            RpcResponse response = sendRequest("tools/call", params, delegatedCredential);
            return toToolResult(response.result());
        } catch (McpException e) {
            if (Thread.currentThread().isInterrupted()) {
                return ToolResult.unknownOutcome(
                    ToolFailureKind.INTERRUPTED, "Tool request was interrupted");
            }
            log.warn("MCP tool {} on server {} failed", toolName, config.name());
            return ToolResult.unknownOutcome(
                ToolFailureKind.CONNECTION_ERROR, "MCP tool call failed");
        } catch (RuntimeException e) {
            log.warn("MCP tool {} on server {} failed ({})",
                toolName, config.name(), e.getClass().getSimpleName());
            return ToolResult.unknownOutcome(
                ToolFailureKind.EXECUTION_ERROR, "MCP tool call failed");
        }
    }

    private ToolResult toToolResult(Map<String, Object> result) {
        if (Boolean.TRUE.equals(result.get("isError"))) {
            return ToolResult.unknownOutcome(
                ToolFailureKind.INVALID_RESPONSE, "MCP tool call failed");
        }
        StringBuilder text = new StringBuilder();
        Object rawContent = result.get("content");
        if (rawContent instanceof List<?> blocks) {
            for (Object rawBlock : blocks) {
                if (!(rawBlock instanceof Map<?, ?> block)
                    || !"text".equals(block.get("type"))) {
                    continue;
                }
                if (!(block.get("text") instanceof String piece)) {
                    continue;
                }
                if (text.length() > 0) {
                    text.append('\n');
                }
                text.append(piece);
                if (text.length() > ToolResult.MAX_CONTENT_LENGTH) {
                    return ToolResult.unknownOutcome(
                        ToolFailureKind.INVALID_RESPONSE,
                        "MCP tool result exceeded size limit");
                }
            }
        } else if (rawContent != null) {
            return ToolResult.unknownOutcome(
                ToolFailureKind.INVALID_RESPONSE, "MCP tool call failed");
        }
        if (text.length() == 0) {
            Object structured = result.get("structuredContent");
            if (structured != null) {
                try {
                    text.append(json.writeValueAsString(structured));
                } catch (RuntimeException e) {
                    return ToolResult.unknownOutcome(
                        ToolFailureKind.INVALID_RESPONSE, "MCP tool call failed");
                }
            }
        }
        if (text.length() == 0) {
            return ToolResult.unknownOutcome(
                ToolFailureKind.INVALID_RESPONSE, "MCP tool returned no text content");
        }
        if (text.length() > ToolResult.MAX_CONTENT_LENGTH) {
            return ToolResult.unknownOutcome(
                ToolFailureKind.INVALID_RESPONSE, "MCP tool result exceeded size limit");
        }
        return ToolResult.success(text.toString());
    }

    private RpcResponse sendRequest(String method, Map<String, Object> params) {
        return sendRequest(method, params, null);
    }

    private RpcResponse sendRequest(
        String method,
        Map<String, Object> params,
        String delegatedCredential
    ) {
        long id = requestIds.incrementAndGet();
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("jsonrpc", "2.0");
        message.put("id", id);
        message.put("method", method);
        if (params != null && !params.isEmpty()) {
            message.put("params", params);
        }
        HttpReply reply = execute(encode(message), delegatedCredential);
        if (reply.status() < 200 || reply.status() >= 300) {
            throw new McpException("MCP server '" + config.name()
                + "' returned HTTP status " + reply.status());
        }
        Map<String, Object> payload = parseResponse(reply, id);
        if (payload.containsKey("error")) {
            throw new McpException("MCP server '" + config.name()
                + "' returned a JSON-RPC error for " + method);
        }
        if (!(payload.get("result") instanceof Map<?, ?> result)) {
            throw new McpException("MCP server '" + config.name()
                + "' returned an invalid result for " + method);
        }
        return new RpcResponse(castMap(result));
    }

    private void sendNotification(String method) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("jsonrpc", "2.0");
        message.put("method", method);
        HttpReply reply = execute(encode(message), null);
        if (reply.status() < 200 || reply.status() >= 300) {
            throw new McpException("MCP server '" + config.name()
                + "' returned HTTP status " + reply.status());
        }
    }

    private Map<String, Object> parseResponse(HttpReply reply, long id) {
        String contentType = reply.contentType() == null ? "" : reply.contentType();
        int separator = contentType.indexOf(';');
        if (separator >= 0) {
            contentType = contentType.substring(0, separator);
        }
        String mediaType = contentType.trim().toLowerCase(Locale.ROOT);
        if ("application/json".equals(mediaType)) {
            Map<String, Object> message = parseObject(new String(reply.body(), StandardCharsets.UTF_8));
            validateEnvelope(message, id);
            return message;
        }
        if ("text/event-stream".equals(mediaType)) {
            return parseEventStream(reply.body(), id);
        }
        throw invalid("response has an unsupported content type");
    }

    private Map<String, Object> parseEventStream(byte[] bytes, long id) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        StringBuilder data = new StringBuilder();
        boolean hasData = false;
        for (String rawLine : text.split("\n", -1)) {
            String line = rawLine.endsWith("\r")
                ? rawLine.substring(0, rawLine.length() - 1) : rawLine;
            if (line.isEmpty()) {
                if (hasData) {
                    Map<String, Object> matched = matchEvent(data.toString(), id);
                    if (matched != null) {
                        return matched;
                    }
                    data.setLength(0);
                    hasData = false;
                }
                continue;
            }
            if (line.startsWith(":") || !line.startsWith("data:")) {
                continue;
            }
            String value = line.substring(5);
            if (value.startsWith(" ")) {
                value = value.substring(1);
            }
            if (hasData) {
                data.append('\n');
            }
            data.append(value);
            hasData = true;
        }
        if (hasData) {
            Map<String, Object> matched = matchEvent(data.toString(), id);
            if (matched != null) {
                return matched;
            }
        }
        throw invalid("event stream did not contain the JSON-RPC response");
    }

    private Map<String, Object> matchEvent(String data, long id) {
        Map<String, Object> message;
        try {
            message = json.readValue(data, new TypeReference<Map<String, Object>>() {
            });
        } catch (RuntimeException e) {
            return null;
        }
        if (message == null || !idMatches(message.get("id"), id)) {
            return null;
        }
        validateEnvelope(message, id);
        return message;
    }

    private void validateEnvelope(Map<String, Object> message, long id) {
        if (message == null || !"2.0".equals(message.get("jsonrpc"))
            || !idMatches(message.get("id"), id)) {
            throw invalid("response is not a matching JSON-RPC 2.0 message");
        }
    }

    private static boolean idMatches(Object rawId, long id) {
        if (rawId instanceof Number number) {
            return number.longValue() == id;
        }
        return rawId instanceof String text && text.equals(Long.toString(id));
    }

    private Map<String, Object> parseObject(String text) {
        try {
            Map<String, Object> message =
                json.readValue(text, new TypeReference<Map<String, Object>>() {
                });
            if (message == null) {
                throw invalid("response body is not a JSON object");
            }
            return message;
        } catch (RuntimeException e) {
            if (e instanceof McpException mcp) {
                throw mcp;
            }
            throw invalid("response body is not valid JSON");
        }
    }

    private byte[] encode(Map<String, Object> message) {
        try {
            return json.writeValueAsBytes(message);
        } catch (RuntimeException e) {
            throw new McpException("MCP request could not be encoded");
        }
    }

    private HttpReply execute(byte[] requestBody, String delegatedCredential) {
        HttpRequest request;
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(config.endpoint())
                .timeout(config.requestTimeout());
            boolean replaceCredentialHeader = config.credentialHeader() != null
                && delegatedCredential != null;
            for (Map.Entry<String, String> header : config.headers().entrySet()) {
                if (replaceCredentialHeader
                    && header.getKey().equalsIgnoreCase(config.credentialHeader())) {
                    continue;
                }
                builder.header(header.getKey(), header.getValue());
            }
            if (replaceCredentialHeader) {
                builder.header(config.credentialHeader(), delegatedCredential);
            }
            builder.header("Content-Type", "application/json");
            builder.header("Accept", "application/json, text/event-stream");
            String version = protocolVersion;
            if (version != null) {
                builder.header("MCP-Protocol-Version", version);
            }
            String session = sessionId;
            if (session != null) {
                builder.header("Mcp-Session-Id", session);
            }
            request = builder.POST(HttpRequest.BodyPublishers.ofByteArray(requestBody)).build();
        } catch (IllegalArgumentException e) {
            throw new McpException("MCP request could not be prepared");
        }
        CompletableFuture<HttpResponse<InputStream>> future;
        try {
            future = http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (RuntimeException e) {
            log.warn("MCP server {} request could not be sent ({})",
                config.name(), e.getClass().getSimpleName());
            throw new McpException("MCP request failed");
        }
        try {
            HttpResponse<InputStream> response =
                future.get(config.requestTimeout().toMillis(), TimeUnit.MILLISECONDS);
            try (InputStream stream = response.body()) {
                captureSession(response.headers().firstValue("Mcp-Session-Id").orElse(null));
                int status = response.statusCode();
                String contentType = response.headers().firstValue("Content-Type").orElse(null);
                if (status < 200 || status >= 300) {
                    return new HttpReply(status, contentType, new byte[0]);
                }
                byte[] bytes = stream.readNBytes(config.maxResponseBytes() + 1);
                if (bytes.length > config.maxResponseBytes()) {
                    throw invalid("response exceeded the configured size limit");
                }
                return new HttpReply(status, contentType, bytes);
            }
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new McpException("MCP request was interrupted");
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new McpException("MCP request timed out");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            log.warn("MCP server {} request failed ({})",
                config.name(), cause.getClass().getSimpleName());
            throw new McpException("MCP request failed");
        } catch (IOException e) {
            log.warn("MCP server {} response could not be read ({})",
                config.name(), e.getClass().getSimpleName());
            throw new McpException("MCP request failed");
        } catch (RuntimeException e) {
            future.cancel(true);
            if (e instanceof McpException mcp) {
                throw mcp;
            }
            log.warn("MCP server {} request failed ({})",
                config.name(), e.getClass().getSimpleName());
            throw new McpException("MCP request failed");
        }
    }

    private void captureSession(String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        if (value.length() > MAX_SESSION_ID_LENGTH
            || value.chars().anyMatch(c -> c < 0x21 || c > 0x7E)) {
            throw new McpException("MCP server '" + config.name()
                + "' returned an invalid session id");
        }
        if (sessionId == null) {
            sessionId = value;
        }
    }

    private static boolean isValidCredential(String value) {
        try {
            new DelegatedCredential(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }

    private McpException invalid(String detail) {
        return new McpException("MCP server '" + config.name() + "': " + detail);
    }

    private record HttpReply(int status, String contentType, byte[] body) {
    }

    private record RpcResponse(Map<String, Object> result) {
    }

    private static final class McpException extends RuntimeException {

        private McpException(String message) {
            super(message);
        }
    }
}
