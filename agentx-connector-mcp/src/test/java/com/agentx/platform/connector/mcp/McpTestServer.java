package com.agentx.platform.connector.mcp;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * Small loopback Streamable HTTP MCP fake used by connector tests.
 */
final class McpTestServer implements AutoCloseable {

    record Recorded(
        String httpMethod,
        Map<String, String> headers,
        String body,
        Map<String, Object> json
    ) {

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        String rpcMethod() {
            return json != null && json.get("method") instanceof String method ? method : null;
        }

        Object rpcId() {
            return json == null ? null : json.get("id");
        }
    }

    record Reply(int status, String contentType, String body, Map<String, String> headers) {

        static Reply json(String body) {
            return new Reply(200, "application/json", body, Map.of());
        }

        static Reply sse(String body) {
            return new Reply(200, "text/event-stream", body, Map.of());
        }

        static Reply empty(int status) {
            return new Reply(status, null, "", Map.of());
        }

        Reply withHeader(String name, String value) {
            Map<String, String> copy = new LinkedHashMap<>(headers);
            copy.put(name, value);
            return new Reply(status, contentType, body, copy);
        }
    }

    @FunctionalInterface
    interface Handler {
        Reply handle(Recorded request) throws Exception;
    }

    private final HttpServer server;
    private final int port;
    private final JsonMapper json = JsonMapper.builder().build();
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();
    private volatile Handler handler;

    McpTestServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/mcp", this::handle);
        server.start();
        port = server.getAddress().getPort();
    }

    void handler(Handler handler) {
        this.handler = handler;
    }

    String url() {
        return "http://127.0.0.1:" + port + "/mcp";
    }

    List<Recorded> requests() {
        return List.copyOf(requests);
    }

    JsonMapper json() {
        return json;
    }

    Reply resultReply(Recorded request, Object result) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("jsonrpc", "2.0");
        message.put("id", request.rpcId());
        message.put("result", result);
        return Reply.json(json.writeValueAsString(message));
    }

    Reply errorReply(Recorded request, int code, String messageText) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", messageText);
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("jsonrpc", "2.0");
        message.put("id", request.rpcId());
        message.put("error", error);
        return Reply.json(json.writeValueAsString(message));
    }

    /**
     * Installs the minimal happy-path handshake, tools/list and text-result
     * tools/call behavior. The optional callHandler can replace tools/call.
     */
    void installSimpleMcp(
        String protocolVersion,
        String sessionId,
        List<Map<String, Object>> tools,
        Function<Recorded, Reply> callHandler
    ) {
        handler(request -> {
            String method = request.rpcMethod();
            if ("initialize".equals(method)) {
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("protocolVersion", protocolVersion);
                result.put("capabilities", Map.of("tools", Map.of()));
                result.put("serverInfo", Map.of("name", "fake-mcp", "version", "1.0"));
                Reply reply = resultReply(request, result);
                return sessionId == null ? reply : reply.withHeader("Mcp-Session-Id", sessionId);
            }
            if ("notifications/initialized".equals(method)) {
                return Reply.empty(202);
            }
            if ("tools/list".equals(method)) {
                return resultReply(request, Map.of("tools", tools));
            }
            if ("tools/call".equals(method)) {
                if (callHandler != null) {
                    return callHandler.apply(request);
                }
                String name = request.json().get("params") instanceof Map<?, ?> params
                    && params.get("name") instanceof String value ? value : "unknown";
                return resultReply(request, Map.of(
                    "content", List.of(Map.of("type", "text", "text", "MCP result for " + name)),
                    "isError", false));
            }
            return errorReply(request, -32601, "method not found");
        });
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, Object> parsed = null;
            try {
                parsed = json.readValue(body, new TypeReference<Map<String, Object>>() {
                });
            } catch (RuntimeException ignored) {
                // A malformed request is still recorded and passed to the handler.
            }
            Map<String, String> headers = new LinkedHashMap<>();
            exchange.getRequestHeaders().forEach((key, values) -> {
                if (!values.isEmpty()) {
                    headers.put(key.toLowerCase(Locale.ROOT), values.get(0));
                }
            });
            Recorded recorded = new Recorded(exchange.getRequestMethod(), headers, body, parsed);
            requests.add(recorded);
            Handler current = handler;
            Reply reply = current == null ? Reply.empty(500) : current.handle(recorded);
            if (reply == null) {
                reply = Reply.empty(500);
            }
            for (Map.Entry<String, String> header : reply.headers().entrySet()) {
                exchange.getResponseHeaders().add(header.getKey(), header.getValue());
            }
            byte[] bytes = reply.body() == null
                ? new byte[0] : reply.body().getBytes(StandardCharsets.UTF_8);
            if (reply.contentType() != null) {
                exchange.getResponseHeaders().set("Content-Type", reply.contentType());
            }
            if (bytes.length == 0) {
                exchange.sendResponseHeaders(reply.status(), -1);
            } else {
                exchange.sendResponseHeaders(reply.status(), bytes.length);
                try (OutputStream output = exchange.getResponseBody()) {
                    output.write(bytes);
                }
            }
        } catch (Exception e) {
            exchange.sendResponseHeaders(500, -1);
        } finally {
            exchange.close();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
