package com.agentx.platform.runtime.agentscope;

import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.runtime.AgentRunConfiguration;
import com.agentx.platform.core.runtime.ConversationRole;
import com.agentx.platform.core.runtime.ConversationTurn;
import com.agentx.platform.core.runtime.ModelUsage;
import com.agentx.platform.core.approval.ToolApprovalGate;
import com.agentx.platform.core.execution.WriteExecutionLedger;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.WriteToolProvider;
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
import java.util.Set;
import java.util.concurrent.CompletableFuture;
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
        assertTrue(outputs.stream().allMatch(output ->
            output instanceof RuntimeOutput.TextDelta || output instanceof ModelUsage));
        List<ModelUsage> usage = outputs.stream()
            .filter(ModelUsage.class::isInstance)
            .map(ModelUsage.class::cast)
            .toList();
        assertEquals(1, usage.size());
        assertEquals("scripted-model", usage.get(0).modelName());
        assertEquals(10, usage.get(0).inputTokens());
        assertEquals(12, usage.get(0).outputTokens());
        assertEquals(22, usage.get(0).totalTokens());
        assertEquals(0.01, usage.get(0).timeSeconds(), 0.0001);
        assertTrue(!usage.get(0).modelCallId().isBlank());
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
    void previousSuccessfulTurnsAreMappedInOrderAndNotRetainedBetweenRuns() {
        ScriptedModel model = new ScriptedModel(List.of(chunk("Ada", "stop", 1)));
        AgentScopeRuntime runtime = new AgentScopeRuntime(model, "prompt", 2);
        RuntimeRequest withHistory = new RuntimeRequest(
            "run_2", "sess_1", "tenant-a", "workspace-1", "alice", "agent-1",
            "what is my name?",
            Map.of(),
            List.of(
                new ConversationTurn(ConversationRole.USER, "my name is Ada"),
                new ConversationTurn(ConversationRole.ASSISTANT, "Hi Ada")
            )
        );

        runtime.stream(withHistory).collectList().block(Duration.ofSeconds(10));
        runtime.stream(REQUEST).collectList().block(Duration.ofSeconds(10));

        List<Msg> withHistoryMessages = model.messages.get(0).stream()
            .filter(message -> message.getRole() != MsgRole.SYSTEM)
            .toList();
        assertEquals(List.of(MsgRole.USER, MsgRole.ASSISTANT, MsgRole.USER),
            withHistoryMessages.stream().map(Msg::getRole).toList());
        assertEquals(List.of("my name is Ada", "Hi Ada", "what is my name?"),
            withHistoryMessages.stream().map(Msg::getTextContent).toList());
        List<Msg> withoutHistoryMessages = model.messages.get(1).stream()
            .filter(message -> message.getRole() != MsgRole.SYSTEM)
            .toList();
        assertEquals(List.of("hello"),
            withoutHistoryMessages.stream().map(Msg::getTextContent).toList());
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

    @Test
    void concurrentManagedRunsResolveTheirOwnModelRefAndReportTheActualModel() throws Exception {
        ScriptedModel defaultModel = new ScriptedModel(
            List.of(chunk("default answer", "stop", 1)), "model-default");
        ScriptedModel fastModel = new ScriptedModel(
            List.of(chunk("fast answer", "stop", 1)), "model-fast");
        ModelRegistry registry = new ModelRegistry(Map.of(
            "default", new ModelRegistry.Registration("default", defaultModel, 3, 1),
            "fast", new ModelRegistry.Registration("fast", fastModel, 2, 2)));
        AgentScopeRuntime runtime = new AgentScopeRuntime(
            registry, "Use the pinned model.",
            ReadOnlyToolProvider.none(), WriteToolProvider.none(),
            ToolApprovalGate.denyAll(), WriteExecutionLedger.inMemory(), false, null);
        RuntimeRequest a = managedRequest(
            "run_model_a", new AgentRunConfiguration(1, "prompt A", "default", Set.of()));
        RuntimeRequest b = managedRequest(
            "run_model_b", new AgentRunConfiguration(1, "prompt B", "fast", Set.of()));

        CompletableFuture<List<RuntimeOutput>> first = CompletableFuture.supplyAsync(
            () -> runtime.stream(a).collectList().block(Duration.ofSeconds(10)));
        CompletableFuture<List<RuntimeOutput>> second = CompletableFuture.supplyAsync(
            () -> runtime.stream(b).collectList().block(Duration.ofSeconds(10)));

        assertEquals("default answer", text(first.get()));
        assertEquals("fast answer", text(second.get()));
        assertEquals(1, defaultModel.calls.get());
        assertEquals(1, fastModel.calls.get());
        assertEquals("model-default", first.get().stream()
            .filter(ModelUsage.class::isInstance).map(ModelUsage.class::cast)
            .findFirst().orElseThrow().modelName());
        assertEquals("model-fast", second.get().stream()
            .filter(ModelUsage.class::isInstance).map(ModelUsage.class::cast)
            .findFirst().orElseThrow().modelName());
    }

    @Test
    void removedModelRefFailsTheRunWithoutFallingBackToDefault() {
        ScriptedModel defaultModel = new ScriptedModel(
            List.of(chunk("must not run", "stop", 1)), "model-default");
        ModelRegistry registry = new ModelRegistry(Map.of(
            "default", new ModelRegistry.Registration("default", defaultModel, 3, 1)));
        AgentScopeRuntime runtime = new AgentScopeRuntime(
            registry, "prompt", ReadOnlyToolProvider.none(), WriteToolProvider.none(),
            ToolApprovalGate.denyAll(), WriteExecutionLedger.inMemory(), false, null);
        RuntimeRequest removed = managedRequest(
            "run_removed_model",
            new AgentRunConfiguration(1, "prompt", "removed", Set.of()));

        assertThrows(RuntimeException.class, () ->
            runtime.stream(removed).collectList().block(Duration.ofSeconds(5)));
        assertEquals(0, defaultModel.calls.get());
    }

    @Test
    void unmanagedLegacyRunUsesTheDefaultRegistryEntry() {
        ScriptedModel defaultModel = new ScriptedModel(
            List.of(chunk("legacy default", "stop", 1)), "model-default");
        ScriptedModel fastModel = new ScriptedModel(
            List.of(chunk("must not run", "stop", 1)), "model-fast");
        ModelRegistry registry = new ModelRegistry(Map.of(
            "default", new ModelRegistry.Registration("default", defaultModel, 3, 1),
            "fast", new ModelRegistry.Registration("fast", fastModel, 3, 1)));
        AgentScopeRuntime runtime = new AgentScopeRuntime(
            registry, "prompt", ReadOnlyToolProvider.none(), WriteToolProvider.none(),
            ToolApprovalGate.denyAll(), WriteExecutionLedger.inMemory(), false, null);

        List<RuntimeOutput> outputs = runtime.stream(REQUEST)
            .collectList().block(Duration.ofSeconds(5));

        assertEquals("legacy default", text(outputs));
        assertEquals(1, defaultModel.calls.get());
        assertEquals(0, fastModel.calls.get());
    }

    private static RuntimeRequest managedRequest(
        String runId,
        AgentRunConfiguration configuration
    ) {
        return new RuntimeRequest(
            runId, "sess_" + runId, "tenant-a", "workspace-1", "alice", "agent-1",
            "hello", Map.of(), List.of(), Set.of(), configuration);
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
        private final String modelName;
        private final AtomicInteger calls = new AtomicInteger();
        private final List<List<Msg>> messages = new ArrayList<>();

        private ScriptedModel(List<ChatResponse> responses) {
            this(responses, "scripted-model");
        }

        private ScriptedModel(List<ChatResponse> responses, String modelName) {
            this.responses = responses;
            this.modelName = modelName;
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
            return modelName;
        }
    }
}
