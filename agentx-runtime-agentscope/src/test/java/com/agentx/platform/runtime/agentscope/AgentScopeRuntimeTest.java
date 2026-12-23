package com.agentx.platform.runtime.agentscope;

import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentScopeRuntimeTest {

    private static final RuntimeRequest REQUEST = new RuntimeRequest(
        "run_1", "sess_1", "tenant-a", "workspace-1", "alice", "agent-1",
        "hello", Map.of("page", "customer:42")
    );

    @Test
    void mapsAgentScopeStreamingEventsToPlatformDeltas() {
        ScriptedModel model = new ScriptedModel(List.of(
            chunk("Hel", null, 0),
            chunk("lo", null, 0),
            chunk("", "stop", 12)
        ));
        AgentScopeRuntime runtime = new AgentScopeRuntime(model, "Be concise.", 3);

        List<RuntimeOutput> outputs = runtime.stream(REQUEST)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals("Hello", text(outputs));
        assertTrue(outputs.stream().allMatch(RuntimeOutput.TextDelta.class::isInstance));
        assertEquals(1, model.calls.get());
        assertTrue(model.messages.get(0).stream().anyMatch(message ->
            message.getRole() == MsgRole.SYSTEM && "Be concise.".equals(message.getTextContent())));
        assertTrue(model.messages.get(0).stream().anyMatch(message ->
            message.getRole() == MsgRole.USER && "hello".equals(message.getTextContent())));
    }

    @Test
    void emptyTextChunksAreNotEmitted() {
        ScriptedModel model = new ScriptedModel(List.of(
            chunk("", null, 0),
            chunk("only", "stop", 0)
        ));
        AgentScopeRuntime runtime = new AgentScopeRuntime(model, "prompt", 2);

        List<RuntimeOutput> outputs = runtime.stream(REQUEST)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals("only", text(outputs));
    }

    @Test
    void providerFailurePropagatesAsARuntimeError() {
        Model failingModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(
                List<Msg> messages,
                List<ToolSchema> tools,
                GenerateOptions options
            ) {
                return Flux.error(new IllegalStateException("provider unavailable"));
            }

            @Override
            public String getModelName() {
                return "failing-model";
            }
        };
        AgentScopeRuntime runtime = new AgentScopeRuntime(failingModel, "prompt", 2);

        assertThrows(RuntimeException.class, () ->
            runtime.stream(REQUEST).collectList().block(Duration.ofSeconds(5)));
    }

    private static String text(List<RuntimeOutput> outputs) {
        StringBuilder text = new StringBuilder();
        for (RuntimeOutput output : outputs) {
            if (output instanceof RuntimeOutput.TextDelta delta) {
                text.append(delta.text());
            }
        }
        return text.toString();
    }

    private static ChatResponse chunk(String text, String finishReason, int outputTokens) {
        List<ContentBlock> content = text.isEmpty()
            ? List.of()
            : List.of(TextBlock.builder().text(text).build());
        return ChatResponse.builder()
            .id("chatcmpl-test")
            .content(content)
            .usage(ChatUsage.builder()
                .inputTokens(10)
                .outputTokens(outputTokens)
                .time(0.01)
                .build())
            .finishReason(finishReason)
            .build();
    }

    private static final class ScriptedModel implements Model {

        private final List<ChatResponse> responses;
        private final AtomicInteger calls = new AtomicInteger();
        private final List<List<Msg>> messages = new ArrayList<>();

        private ScriptedModel(List<ChatResponse> responses) {
            this.responses = responses;
        }

        @Override
        public Flux<ChatResponse> stream(
            List<Msg> messages,
            List<ToolSchema> tools,
            GenerateOptions options
        ) {
            calls.incrementAndGet();
            this.messages.add(List.copyOf(messages));
            return Flux.fromIterable(responses);
        }

        @Override
        public String getModelName() {
            return "scripted-model";
        }
    }
}
