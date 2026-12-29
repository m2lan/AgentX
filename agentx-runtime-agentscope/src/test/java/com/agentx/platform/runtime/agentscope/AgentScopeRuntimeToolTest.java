package com.agentx.platform.runtime.agentscope;

import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.RetrievalCitationSource;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolResult;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentScopeRuntimeToolTest {

    private static final RuntimeRequest ALICE = new RuntimeRequest(
        "run_tool", "sess_tool", "tenant-a", "workspace-1", "alice", "agent-1",
        "lookup the customer", Map.of()
    );

    @Test
    void runsAnAuthorizedReadOnlyToolAndMapsOnlyPlatformEvents() {
        AtomicReference<ToolInvocation> received = new AtomicReference<>();
        ReadOnlyTool tool = tool(invocation -> {
            received.set(invocation);
            return ToolResult.success("{\"id\":\"42\",\"name\":\"Ada\"}");
        });
        ScriptedModel model = new ScriptedModel();
        model.enqueue(List.of(toolCall("call_1", "lookup_customer", Map.of("customerId", "42"))));
        model.enqueue(List.of(
            textChunk("Found ", "stop"),
            textChunk("Ada", "stop")
        ));
        AgentScopeRuntime runtime = runtime(model, request -> List.of(tool));

        List<RuntimeOutput> outputs = runtime.stream(ALICE)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals(List.of(
            RuntimeOutput.ToolCallStarted.class,
            RuntimeOutput.ToolCallCompleted.class,
            RuntimeOutput.TextDelta.class,
            RuntimeOutput.TextDelta.class
        ), outputs.stream().map(Object::getClass).toList());
        assertEquals("Found Ada", text(outputs));
        assertEquals(2, model.calls.get());
        assertEquals(List.of("lookup_customer"),
            model.lastTools.stream().map(ToolSchema::getName).toList());

        ToolInvocation invocation = received.get();
        assertEquals("call_1", invocation.callId());
        assertEquals("lookup_customer", invocation.toolName());
        assertEquals(Map.of("customerId", "42"), invocation.arguments());
        assertEquals("tenant-a", invocation.context().tenantId());
        assertEquals("workspace-1", invocation.context().workspaceId());
        assertEquals("alice", invocation.context().externalUserId());
        assertEquals("run_tool", invocation.context().runId());
        assertTrue(model.lastMessages.stream().anyMatch(message ->
            message.getRole() == MsgRole.TOOL
                && toolResultText(message).contains("Ada")));
    }

    @Test
    void toolFailureIsReturnedToTheModelAsErrorButNotAsAnException() {
        ReadOnlyTool tool = tool(invocation -> {
            throw new IllegalStateException("upstream included a secret");
        });
        ScriptedModel model = new ScriptedModel();
        model.enqueue(List.of(toolCall("call_2", "lookup_customer", Map.of("customerId", "42"))));
        model.enqueue(List.of(textChunk("Sorry, lookup failed.", "stop")));
        AgentScopeRuntime runtime = runtime(model, request -> List.of(tool));

        List<RuntimeOutput> outputs = runtime.stream(ALICE)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertTrue(outputs.stream().anyMatch(RuntimeOutput.ToolCallStarted.class::isInstance));
        assertTrue(outputs.stream().anyMatch(RuntimeOutput.ToolCallFailed.class::isInstance));
        assertEquals("Sorry, lookup failed.", text(outputs));
        assertTrue(model.lastMessages.stream().anyMatch(message ->
            message.getRole() == MsgRole.TOOL
                && "Tool execution failed".equals(toolResultText(message))),
            () -> model.lastMessages.stream()
                .map(message -> message.getRole() + ":" + toolResultText(message))
                .toList().toString());
        assertFalse(outputs.toString().contains("secret"));
    }

    @Test
    void providerIsEvaluatedForTheAuthenticatedRunAndCanDenyTools() {
        ReadOnlyTool tool = tool(invocation -> ToolResult.success("not allowed"));
        AtomicInteger invocations = new AtomicInteger();
        ReadOnlyToolProvider provider = request -> {
            invocations.incrementAndGet();
            return "alice".equals(request.externalUserId()) ? List.of(tool) : List.of();
        };
        ScriptedModel bobModel = new ScriptedModel();
        bobModel.enqueue(List.of(textChunk("plain answer", "stop")));
        AgentScopeRuntime runtime = runtime(bobModel, provider);
        RuntimeRequest bob = new RuntimeRequest(
            "run_bob", "sess_tool", "tenant-a", "workspace-1", "bob", "agent-1",
            "hello", Map.of()
        );

        assertEquals("plain answer", text(runtime.stream(bob).collectList()
            .block(Duration.ofSeconds(10))));

        assertEquals(1, invocations.get());
        assertTrue(bobModel.lastTools.isEmpty());
    }

    @Test
    void duplicateToolNamesFailTheRunBeforeCallingTheModel() {
        ReadOnlyTool tool = tool(invocation -> ToolResult.success("x"));
        ScriptedModel model = new ScriptedModel();
        AgentScopeRuntime runtime = runtime(model, request -> List.of(tool, tool));

        assertThrows(IllegalArgumentException.class, () -> runtime.stream(ALICE)
            .collectList()
            .block(Duration.ofSeconds(5)));
        assertEquals(0, model.calls.get());
    }

    @Test
    void roleSnapshotFromTheRunIsCarriedToTheInvocationContext() {
        AtomicReference<ToolInvocation> received = new AtomicReference<>();
        ReadOnlyTool tool = tool(invocation -> {
            received.set(invocation);
            return ToolResult.success("ok");
        });
        ScriptedModel model = new ScriptedModel();
        model.enqueue(List.of(toolCall("call_roles", "lookup_customer", Map.of("customerId", "42"))));
        model.enqueue(List.of(textChunk("done", "stop")));
        RuntimeRequest request = new RuntimeRequest(
            "run_roles", "sess_tool", "tenant-a", "workspace-1", "alice", "agent-1",
            "lookup the customer", Map.of(), List.of(), Set.of("analyst", "approver"));

        runtime(model, ignored -> List.of(tool)).stream(request)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals(Set.of("analyst", "approver"), received.get().context().roles());
    }

    @Test
    void retrievalToolEmitsBoundedCitationsBetweenStartAndCompletion() {
        List<RetrievalCitation> citations = List.of(new RetrievalCitation(
            "kb-a", "doc-1", "Orders.md", "chunk-1", "parent-1",
            "Orders > Status", "line:10-12", 0.87, "订单状态说明"));
        ReadOnlyTool tool = retrievalTool("knowledge_search", citations);
        ScriptedModel model = new ScriptedModel();
        model.enqueue(List.of(toolCall("call_retrieval", "knowledge_search",
            Map.of("query", "订单状态"))));
        model.enqueue(List.of(textChunk("Cited answer", "stop")));

        List<RuntimeOutput> outputs = runtime(model, request -> List.of(tool))
            .stream(ALICE).collectList().block(Duration.ofSeconds(10));

        assertEquals(List.of(
            RuntimeOutput.ToolCallStarted.class,
            RuntimeOutput.RetrievalCompleted.class,
            RuntimeOutput.ToolCallCompleted.class,
            RuntimeOutput.TextDelta.class
        ), outputs.stream().map(Object::getClass).toList());
        RuntimeOutput.RetrievalCompleted retrieval =
            (RuntimeOutput.RetrievalCompleted) outputs.stream()
                .filter(RuntimeOutput.RetrievalCompleted.class::isInstance)
                .findFirst().orElseThrow();
        assertEquals("call_retrieval", retrieval.toolCallId());
        assertEquals(citations, retrieval.citations());
        assertTrue(retrieval.citations().get(0).excerpt().length() <= 300);
        assertEquals(0.87, retrieval.citations().get(0).score(), 0.0001);
        assertFalse(outputs.toString().contains("vector"));
    }

    private static AgentScopeRuntime runtime(ScriptedModel model, ReadOnlyToolProvider provider) {
        return new AgentScopeRuntime(model, "Use tools when useful.", 4, 1, provider);
    }

    private static ReadOnlyTool tool(java.util.function.Function<ToolInvocation, ToolResult> body) {
        ToolDescriptor descriptor = new ToolDescriptor(
            "lookup_customer",
            "Look up a customer by id. Read only.",
            Map.of(
                "type", "object",
                "properties", Map.of("customerId", Map.of("type", "string")),
                "required", List.of("customerId"),
                "additionalProperties", false
            )
        );
        return new ReadOnlyTool() {
            @Override
            public ToolDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ToolResult invoke(ToolInvocation invocation) {
                return body.apply(invocation);
            }
        };
    }

    private static ReadOnlyTool retrievalTool(
        String name,
        List<RetrievalCitation> citations
    ) {
        return new RetrievalTool(name, citations);
    }

    private static final class RetrievalTool
        implements ReadOnlyTool, RetrievalCitationSource {

        private final String name;
        private final List<RetrievalCitation> citations;
        private final Map<String, List<RetrievalCitation>> pending =
            new ConcurrentHashMap<>();

        private RetrievalTool(String name, List<RetrievalCitation> citations) {
            this.name = name;
            this.citations = citations;
        }

        @Override
        public ToolDescriptor descriptor() {
            return new ToolDescriptor(
                name, "Retrieve cited evidence",
                Map.of("type", "object",
                    "properties", Map.of("query", Map.of("type", "string")),
                    "required", List.of("query"),
                    "additionalProperties", false));
        }

        @Override
        public ToolResult invoke(ToolInvocation invocation) {
            pending.put(invocation.callId(), citations);
            return ToolResult.success("cited evidence");
        }

        @Override
        public List<RetrievalCitation> drainCitations(String toolCallId) {
            return pending.remove(toolCallId);
        }
    }

    private static ChatResponse toolCall(String id, String name, Map<String, Object> input) {
        return ChatResponse.builder()
            .id("chatcmpl-tool")
            .content(List.<ContentBlock>of(ToolUseBlock.builder()
                .id(id)
                .name(name)
                .input(input)
                .build()))
            .finishReason("tool_calls")
            .build();
    }

    private static ChatResponse textChunk(String text, String finishReason) {
        return ChatResponse.builder()
            .id("chatcmpl-text")
            .content(List.of(TextBlock.builder().text(text).build()))
            .finishReason(finishReason)
            .build();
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

    private static String toolResultText(Msg message) {
        return message.getContent().stream()
            .filter(ToolResultBlock.class::isInstance)
            .map(ToolResultBlock.class::cast)
            .flatMap(result -> result.getOutput().stream())
            .filter(TextBlock.class::isInstance)
            .map(TextBlock.class::cast)
            .map(TextBlock::getText)
            .collect(Collectors.joining());
    }

    private static final class ScriptedModel implements Model {

        private final Deque<List<ChatResponse>> turns = new ArrayDeque<>();
        private final AtomicInteger calls = new AtomicInteger();
        private List<ToolSchema> lastTools = List.of();
        private List<Msg> lastMessages = List.of();

        private void enqueue(List<ChatResponse> turn) {
            turns.add(turn);
        }

        @Override
        public Flux<ChatResponse> stream(
            List<Msg> messages,
            List<ToolSchema> tools,
            GenerateOptions options
        ) {
            calls.incrementAndGet();
            lastTools = List.copyOf(tools);
            lastMessages = List.copyOf(messages);
            List<ChatResponse> turn = turns.poll();
            return turn == null
                ? Flux.error(new IllegalStateException("script exhausted"))
                : Flux.fromIterable(turn);
        }

        @Override
        public String getModelName() {
            return "scripted-tool-model";
        }
    }
}
