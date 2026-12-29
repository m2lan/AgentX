package com.agentx.platform.runtime.agentscope;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ModelException;
import io.agentscope.core.model.ToolSchema;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiCompatibleModelTest {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void mapsChatMessagesToolsAuthUsageAndFinalText() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<JsonNode> body = new AtomicReference<>();
        start(exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            path.set(exchange.getRequestURI().getPath());
            body.set(JSON.readTree(exchange.getRequestBody()));
            return new StubResponse(200,
                "{\"id\":\"resp_test\",\"model\":\"ignored-gateway-model\","
                    + "\"choices\":[{\"message\":{\"role\":\"assistant\","
                    + "\"content\":\"Order is ready\"},\"finish_reason\":\"stop\"}],"
                    + "\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":7,"
                    + "\"prompt_tokens_details\":{\"cached_tokens\":2},"
                    + "\"completion_tokens_details\":{\"reasoning_tokens\":1}}}");
        });
        OpenAiCompatibleChatModel model = new OpenAiCompatibleChatModel(
            baseUrl("/v1"), "synthetic-chat-key", "openai-test-model");

        ChatResponse response = model.stream(
            List.of(
                Msg.builderForRole(MsgRole.SYSTEM).textContent("Be concise").build(),
                Msg.builderForRole(MsgRole.USER).textContent("Check order 42").build(),
                Msg.builderForRole(MsgRole.ASSISTANT)
                    .content(new ToolUseBlock("call_1", "lookup", Map.of("id", "42")))
                    .build(),
                Msg.builderForRole(MsgRole.TOOL)
                    .content(ToolResultBlock.builder()
                        .id("call_1")
                        .name("lookup")
                        .output(TextBlock.builder().text("ready").build())
                        .build())
                    .build()),
            List.of(ToolSchema.builder()
                .name("lookup")
                .description("Look up an order")
                .parameters(Map.of("type", "object"))
                .build()),
            GenerateOptions.builder().temperature(0.2).build()
        ).collectList().block(Duration.ofSeconds(10)).get(0);

        assertEquals("Bearer synthetic-chat-key", authorization.get());
        assertEquals("/v1/chat/completions", path.get());
        assertEquals("openai-test-model", body.get().path("model").asText());
        assertEquals(false, body.get().path("stream").asBoolean());
        assertEquals(4, body.get().path("messages").size());
        assertEquals("system", body.get().path("messages").get(0).path("role").asText());
        JsonNode assistant = body.get().path("messages").get(2);
        assertEquals("assistant", assistant.path("role").asText());
        assertEquals("lookup", assistant.path("tool_calls").get(0)
            .path("function").path("name").asText());
        assertEquals("42", assistant.path("tool_calls").get(0)
            .path("function").path("arguments").asText().contains("42") ? "42" : "");
        JsonNode toolResult = body.get().path("messages").get(3);
        assertEquals("tool", toolResult.path("role").asText());
        assertEquals("call_1", toolResult.path("tool_call_id").asText());
        assertEquals("ready", toolResult.path("content").asText());
        assertEquals("lookup", body.get().path("tools").get(0)
            .path("function").path("name").asText());
        assertEquals(0.2, body.get().path("temperature").asDouble(), 0.0001);

        assertEquals("openai-test-model", model.getModelName());
        assertEquals("resp_test", response.getId());
        assertEquals("Order is ready", response.getContent().stream()
            .filter(TextBlock.class::isInstance)
            .map(TextBlock.class::cast)
            .findFirst().orElseThrow().getText());
        assertEquals(5, response.getUsage().getInputTokens());
        assertEquals(7, response.getUsage().getOutputTokens());
        assertEquals(2, response.getUsage().getCachedTokens());
        assertEquals(1, response.getUsage().getReasoningTokens());
        assertEquals(12, response.getUsage().getTotalTokens());
        assertEquals("stop", response.getFinishReason());
    }

    @Test
    void mapsStreamedToolCallPayloadIntoPlatformToolUseBlock() throws Exception {
        start(exchange -> new StubResponse(200,
            "{\"id\":\"resp_tool\",\"choices\":[{\"message\":{\"role\":\"assistant\","
                + "\"content\":null,\"tool_calls\":[{\"id\":\"call_42\","
                + "\"type\":\"function\",\"function\":{\"name\":\"lookup\","
                + "\"arguments\":\"{\\\"id\\\":\\\"42\\\"}\"}}]},"
                + "\"finish_reason\":\"tool_calls\"}],\"usage\":{}}"));
        OpenAiCompatibleChatModel model = new OpenAiCompatibleChatModel(
            baseUrl("/v1"), "synthetic-key", "openai-test-model");

        ChatResponse response = model.stream(
            List.of(Msg.builderForRole(MsgRole.USER).textContent("Look it up").build()),
            List.of(),
            null
        ).blockFirst(Duration.ofSeconds(10));

        ToolUseBlock toolUse = response.getContent().stream()
            .filter(ToolUseBlock.class::isInstance)
            .map(ToolUseBlock.class::cast)
            .findFirst().orElseThrow();
        assertEquals("call_42", toolUse.getId());
        assertEquals("lookup", toolUse.getName());
        assertEquals("42", toolUse.getInput().get("id"));
        assertEquals("tool_calls", response.getFinishReason());
    }

    @Test
    void providerFailureIsSafeAndRedirectsAreDisabled() throws Exception {
        start(exchange -> new StubResponse(500, "upstream-secret-body"));
        OpenAiCompatibleChatModel rejected = new OpenAiCompatibleChatModel(
            baseUrl("/v1"), "synthetic-key", "openai-test-model");

        ModelException failure = assertThrows(
            ModelException.class, () -> rejected.stream(
                List.of(Msg.builderForRole(MsgRole.USER).textContent("hello").build()),
                List.of(),
                null
            ).collectList().block(Duration.ofSeconds(10)));
        assertTrue(failure.getMessage().contains("HTTP 500"));
        assertFalse(failure.getMessage().contains("upstream-secret"));

        server.stop(0);
        server = null;
        AtomicInteger redirected = new AtomicInteger();
        start(exchange -> {
            if (exchange.getRequestURI().getPath().endsWith("/redirected")) {
                redirected.incrementAndGet();
                return new StubResponse(200,
                    "{\"choices\":[{\"message\":{\"content\":\"bad\"}}]}");
            }
            exchange.getResponseHeaders().add("Location", baseUrl("") + "/redirected");
            return new StubResponse(302, "redirect-secret");
        });
        OpenAiCompatibleChatModel redirectedModel = new OpenAiCompatibleChatModel(
            baseUrl("/v1"), "synthetic-key", "openai-test-model");
        ModelException redirectFailure = assertThrows(
            ModelException.class, () -> redirectedModel.stream(
                List.of(Msg.builderForRole(MsgRole.USER).textContent("hello").build()),
                List.of(),
                null
            ).collectList().block(Duration.ofSeconds(10)));
        assertTrue(redirectFailure.getMessage().contains("HTTP 302"));
        assertFalse(redirectFailure.getMessage().contains("redirect-secret"));
        assertEquals(0, redirected.get());
    }

    @Test
    void invalidProviderConfigurationFailsFast() {
        assertThrows(IllegalArgumentException.class, () ->
            new OpenAiCompatibleChatModel("   ", "key", "model"));
        assertThrows(IllegalArgumentException.class, () ->
            new OpenAiCompatibleChatModel("http://127.0.0.1:1/v1", " ", "model"));
        assertThrows(IllegalArgumentException.class, () ->
            new OpenAiCompatibleChatModel("http://127.0.0.1:1/v1", "key", " "));
        assertThrows(IllegalArgumentException.class, () ->
            new OpenAiCompatibleChatModel("ftp://127.0.0.1/v1", "key", "model"));
    }

    private void start(Function<HttpExchange, StubResponse> handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            StubResponse response;
            try {
                response = handler.apply(exchange);
            } catch (RuntimeException failure) {
                response = new StubResponse(500, "stub failure");
            }
            byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(response.status(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    private String baseUrl(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private record StubResponse(int status, String body) {
    }
}
