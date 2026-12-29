package com.agentx.platform.runtime.agentscope;

import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatModelBase;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ModelException;
import io.agentscope.core.model.ToolSchema;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Minimal OpenAI Chat Completions compatible model for server-side provider
 * routing (OpenAI, vLLM, Ollama's compatibility endpoint and similar gateways).
 *
 * <p>Credentials, base URLs and provider errors never leave the server. HTTP
 * redirects are disabled, response bodies are bounded, and non-2xx failures
 * produce a fixed safe {@link ModelException} without the upstream body. The
 * adapter deliberately uses non-streaming Chat Completions: AgentScope exposes
 * the final assistant message, text tool calls and usage through the same
 * platform event contract without fabricating incremental platform deltas.</p>
 */
public final class OpenAiCompatibleChatModel extends ChatModelBase {

    public static final String PROVIDER = "openai-compatible";
    public static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    private final URI endpoint;
    private final String apiKey;
    private final String modelName;
    private final Duration timeout;
    private final int maxResponseBytes;
    private final ObjectMapper json;
    private final HttpClient http;

    public OpenAiCompatibleChatModel(
        String baseUrl,
        String apiKey,
        String modelName
    ) {
        this(baseUrl, apiKey, modelName, DEFAULT_TIMEOUT, MAX_RESPONSE_BYTES);
    }

    public OpenAiCompatibleChatModel(
        String baseUrl,
        String apiKey,
        String modelName,
        Duration timeout,
        int maxResponseBytes
    ) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("baseUrl is required for openai-compatible models");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("apiKey is required for openai-compatible models");
        }
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("modelName is required for openai-compatible models");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        if (maxResponseBytes < 1) {
            throw new IllegalArgumentException("maxResponseBytes must be positive");
        }
        this.endpoint = endpoint(baseUrl);
        this.apiKey = apiKey;
        this.modelName = modelName.strip();
        this.timeout = timeout;
        this.maxResponseBytes = maxResponseBytes;
        this.json = JsonMapper.builder().build();
        this.http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(timeout)
            .build();
    }

    @Override
    protected Flux<ChatResponse> doStream(
        List<Msg> messages,
        List<ToolSchema> tools,
        GenerateOptions options
    ) {
        return Mono.fromCallable(() -> complete(messages, tools, options))
            .subscribeOn(Schedulers.boundedElastic())
            .flux();
    }

    @Override
    public String getModelName() {
        return modelName;
    }

    private ChatResponse complete(
        List<Msg> messages,
        List<ToolSchema> tools,
        GenerateOptions options
    ) {
        try {
            byte[] requestBody = json.writeValueAsBytes(request(messages, tools, options));
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(requestBody))
                .build();
            HttpResponse<InputStream> response = http.send(
                request, HttpResponse.BodyHandlers.ofInputStream());
            byte[] body = readBounded(response.body());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ModelException(
                    "OpenAI-compatible model request was rejected (HTTP "
                        + response.statusCode() + ")",
                    PROVIDER, modelName);
            }
            return parseResponse(body);
        } catch (ModelException safe) {
            throw safe;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unsafe("OpenAI-compatible model request was interrupted");
        } catch (IOException | RuntimeException failure) {
            // Never surface upstream bodies, URLs with credentials or arbitrary
            // gateway messages through the model error path.
            throw unsafe("OpenAI-compatible model request failed");
        }
    }

    private ModelException unsafe(String message) {
        return new ModelException(message, PROVIDER, modelName);
    }

    private ObjectNode request(
        List<Msg> messages,
        List<ToolSchema> tools,
        GenerateOptions options
    ) {
        ObjectNode root = json.createObjectNode();
        root.put("model", modelName);
        root.put("stream", false);
        ArrayNode serializedMessages = root.putArray("messages");
        for (Msg message : messages == null ? List.<Msg>of() : messages) {
            appendMessage(serializedMessages, message);
        }
        if (tools != null && !tools.isEmpty()) {
            ArrayNode serializedTools = root.putArray("tools");
            for (ToolSchema tool : tools) {
                ObjectNode entry = serializedTools.addObject();
                entry.put("type", "function");
                ObjectNode function = entry.putObject("function");
                function.put("name", tool.getName());
                if (tool.getDescription() != null) {
                    function.put("description", tool.getDescription());
                }
                JsonNode parameters = tool.getParameters() == null
                    ? json.createObjectNode()
                    : json.valueToTree(tool.getParameters());
                if (parameters == null || !parameters.isObject()) {
                    parameters = json.createObjectNode().put("type", "object");
                }
                function.set("parameters", parameters);
            }
        }
        if (options != null) {
            if (options.getTemperature() != null) {
                root.put("temperature", options.getTemperature());
            }
            if (options.getTopP() != null) {
                root.put("top_p", options.getTopP());
            }
            if (options.getMaxTokens() != null) {
                root.put("max_tokens", options.getMaxTokens());
            }
            if (options.getMaxCompletionTokens() != null) {
                root.put("max_completion_tokens", options.getMaxCompletionTokens());
            }
            if (options.getParallelToolCalls() != null) {
                root.put("parallel_tool_calls", options.getParallelToolCalls());
            }
        }
        return root;
    }

    private void appendMessage(ArrayNode target, Msg message) {
        if (message == null) {
            return;
        }
        List<ContentBlock> blocks = message.getContent() == null
            ? List.of() : message.getContent();
        if (message.getRole() == MsgRole.TOOL) {
            for (ContentBlock block : blocks) {
                if (block instanceof ToolResultBlock result) {
                    ObjectNode serialized = target.addObject();
                    serialized.put("role", "tool");
                    serialized.put("tool_call_id", result.getId() == null ? "" : result.getId());
                    serialized.put("content", textOf(result.getOutput()));
                }
            }
            return;
        }
        ObjectNode serialized = target.addObject();
        serialized.put("role", switch (message.getRole()) {
            case SYSTEM -> "system";
            case ASSISTANT -> "assistant";
            default -> "user";
        });
        String text = textOf(blocks);
        if (message.getRole() == MsgRole.ASSISTANT) {
            List<ToolUseBlock> toolCalls = new ArrayList<>();
            for (ContentBlock block : blocks) {
                if (block instanceof ToolUseBlock toolUse) {
                    toolCalls.add(toolUse);
                }
            }
            if (!text.isEmpty()) {
                serialized.put("content", text);
            } else if (!toolCalls.isEmpty()) {
                serialized.putNull("content");
            } else {
                serialized.put("content", "");
            }
            if (!toolCalls.isEmpty()) {
                ArrayNode calls = serialized.putArray("tool_calls");
                for (ToolUseBlock toolUse : toolCalls) {
                    ObjectNode call = calls.addObject();
                    call.put("id", toolUse.getId() == null ? "" : toolUse.getId());
                    call.put("type", "function");
                    ObjectNode function = call.putObject("function");
                    function.put("name", toolUse.getName() == null ? "" : toolUse.getName());
                    function.put("arguments", writeArguments(toolUse.getInput()));
                }
            }
        } else {
            serialized.put("content", text);
        }
    }

    private String writeArguments(Map<String, Object> arguments) {
        try {
            return json.writeValueAsString(arguments == null ? Map.of() : arguments);
        } catch (RuntimeException failure) {
            return "{}";
        }
    }

    private static String textOf(List<ContentBlock> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (ContentBlock block : blocks) {
            if (block instanceof TextBlock textBlock && textBlock.getText() != null) {
                text.append(textBlock.getText());
            }
        }
        return text.toString();
    }

    private ChatResponse parseResponse(byte[] body) {
        JsonNode root = json.readTree(body);
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw unsafe("OpenAI-compatible model returned no choices");
        }
        JsonNode choice = choices.get(0);
        JsonNode message = choice.path("message");
        List<ContentBlock> content = new ArrayList<>();
        String text = contentText(message.path("content"));
        if (!text.isEmpty()) {
            content.add(TextBlock.builder().text(text).build());
        }
        JsonNode toolCalls = message.path("tool_calls");
        if (toolCalls.isArray()) {
            for (JsonNode toolCall : toolCalls) {
                JsonNode function = toolCall.path("function");
                String name = function.path("name").asText("");
                if (name.isBlank()) {
                    continue;
                }
                content.add(new ToolUseBlock(
                    toolCall.path("id").asText(""),
                    name,
                    parseArguments(function.path("arguments"))
                ));
            }
        }
        JsonNode usageNode = root.path("usage");
        ChatUsage usage = ChatUsage.builder()
            .inputTokens(usageNode.path("prompt_tokens").asInt(0))
            .outputTokens(usageNode.path("completion_tokens").asInt(0))
            .cachedTokens(usageNode.path("prompt_tokens_details").path("cached_tokens").asInt(0))
            .reasoningTokens(
                usageNode.path("completion_tokens_details").path("reasoning_tokens").asInt(0))
            .time(0)
            .build();
        String id = root.path("id").asText("openai-" + Instant.now().toEpochMilli());
        return ChatResponse.builder()
            .id(id)
            .content(content)
            .usage(usage)
            .finishReason(choice.path("finish_reason").asText("stop"))
            .metadata(Map.of("provider", PROVIDER, "model", modelName))
            .build();
    }

    private String contentText(JsonNode content) {
        if (content == null || content.isMissingNode() || content.isNull()) {
            return "";
        }
        if (content.isTextual()) {
            return content.asText();
        }
        if (content.isArray()) {
            StringBuilder text = new StringBuilder();
            for (JsonNode part : content) {
                if (part.path("type").asText("").equals("text")) {
                    text.append(part.path("text").asText(""));
                }
            }
            return text.toString();
        }
        return "";
    }

    private Map<String, Object> parseArguments(JsonNode arguments) {
        if (arguments == null || arguments.isMissingNode() || arguments.isNull()) {
            return Map.of();
        }
        String raw = arguments.isTextual() ? arguments.asText() : arguments.toString();
        if (raw.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode parsed = json.readTree(raw);
            if (!parsed.isObject()) {
                return Map.of();
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> value = json.treeToValue(parsed, LinkedHashMap.class);
            return value == null ? Map.of() : value;
        } catch (RuntimeException malformed) {
            return Map.of();
        }
    }

    private byte[] readBounded(InputStream stream) throws IOException {
        try (InputStream input = stream) {
            byte[] bytes = input.readNBytes(maxResponseBytes + 1);
            if (bytes.length > maxResponseBytes) {
                throw unsafe("OpenAI-compatible model response exceeded the size limit");
            }
            return bytes;
        }
    }

    private static URI endpoint(String baseUrl) {
        String value = baseUrl.strip();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (!value.endsWith("/chat/completions")) {
            value += "/chat/completions";
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("baseUrl is not a valid URI");
        }
        if (uri.getScheme() == null
            || !(uri.getScheme().equalsIgnoreCase("http")
                || uri.getScheme().equalsIgnoreCase("https"))
            || uri.getHost() == null
            || uri.getUserInfo() != null
            || uri.getFragment() != null) {
            throw new IllegalArgumentException(
                "baseUrl must be an http(s) URL without user info or fragment");
        }
        return uri;
    }
}
