package com.agentx.platform.runtime.agentscope;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalGate;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.tool.WriteTool;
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
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentScopeRuntimeWriteToolTest {

    private static final RuntimeRequest REQUEST = new RuntimeRequest(
        "run_write", "sess_write", "tenant-a", "workspace-1", "alice", "agent-1",
        "create a refund", Map.of()
    );
    private static final Map<String, Object> ARGUMENTS = Map.of(
        "orderId", "o-1", "amount", 42);

    @Test
    void approvedWriteToolRunsOnceAndRecordsCompletion() {
        AtomicInteger invocations = new AtomicInteger();
        AtomicReference<ToolInvocation> received = new AtomicReference<>();
        WriteTool writeTool = writeTool(invocation -> {
            invocations.incrementAndGet();
            received.set(invocation);
            return ToolResult.success("refunded");
        });
        RecordingGate gate = new RecordingGate(ToolApprovalStatus.APPROVED);
        ScriptedModel model = modelWithToolThenAnswer();
        AgentScopeRuntime runtime = runtime(model, writeTool, gate);

        List<RuntimeOutput> outputs = runtime.stream(REQUEST)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals(1, invocations.get());
        assertEquals(ARGUMENTS, received.get().arguments());
        assertEquals("alice", received.get().context().externalUserId());
        assertEquals("apr_test", received.get().idempotencyKey(),
            "approved write invocations carry the durable approval id as idempotency key");
        assertEquals("apr_test", gate.requestedApprovalId.get());
        assertEquals("apr_test:true", gate.completed.get());
        assertTrue(outputs.stream().anyMatch(RuntimeOutput.ToolCallStarted.class::isInstance));
        assertTrue(outputs.stream().anyMatch(RuntimeOutput.ToolCallCompleted.class::isInstance));
        assertEquals("Refund done", text(outputs));
        assertTrue(toolResultText(model.lastMessages).contains("refunded"));
    }

    @Test
    void rejectedWriteNeverInvokesTheToolAndTellsTheModelWhy() {
        AtomicInteger invocations = new AtomicInteger();
        WriteTool writeTool = writeTool(invocation -> {
            invocations.incrementAndGet();
            return ToolResult.success("should-not-happen");
        });
        RecordingGate gate = new RecordingGate(ToolApprovalStatus.REJECTED);
        ScriptedModel model = modelWithToolThenAnswer();

        List<RuntimeOutput> outputs = runtime(model, writeTool, gate).stream(REQUEST)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals(0, invocations.get());
        assertTrue(outputs.stream().anyMatch(RuntimeOutput.ToolCallFailed.class::isInstance));
        assertEquals("Refund done", text(outputs));
        assertTrue(toolResultText(model.lastMessages).contains("rejected by the user"));
        assertEquals(null, gate.completed.get());
    }

    @Test
    void approvalInfrastructureFailureDoesNotInvokeTheToolOrLeakItsMessage() {
        AtomicInteger invocations = new AtomicInteger();
        WriteTool writeTool = writeTool(invocation -> {
            invocations.incrementAndGet();
            return ToolResult.success("should-not-happen");
        });
        ToolApprovalGate failingGate = new ToolApprovalGate() {
            @Override
            public ToolApproval requestApproval(ToolInvocation invocation) {
                throw new IllegalStateException("database password is secret");
            }

            @Override
            public void complete(String approvalId, boolean success) {
                throw new AssertionError("complete should not be called");
            }
        };
        ScriptedModel model = modelWithToolThenAnswer();

        List<RuntimeOutput> outputs = runtime(model, writeTool, failingGate).stream(REQUEST)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals(0, invocations.get());
        assertTrue(outputs.stream().anyMatch(RuntimeOutput.ToolCallFailed.class::isInstance));
        assertEquals("Refund done", text(outputs));
        String toolText = toolResultText(model.lastMessages);
        assertTrue(toolText.contains("approval is unavailable"));
        assertFalse(toolText.contains("secret"));
    }

    private static AgentScopeRuntime runtime(
        ScriptedModel model,
        WriteTool writeTool,
        ToolApprovalGate gate
    ) {
        return new AgentScopeRuntime(
            model,
            "Use tools carefully.",
            4,
            1,
            ReadOnlyToolProvider.none(),
            request -> List.of(writeTool),
            gate
        );
    }

    private static WriteTool writeTool(
        java.util.function.Function<ToolInvocation, ToolResult> body
    ) {
        ToolDescriptor descriptor = new ToolDescriptor(
            "create_refund",
            "Create a refund for an order. Requires user approval.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "orderId", Map.of("type", "string"),
                    "amount", Map.of("type", "integer")
                ),
                "required", List.of("orderId", "amount"),
                "additionalProperties", false
            )
        );
        return new WriteTool() {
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

    private static ScriptedModel modelWithToolThenAnswer() {
        ScriptedModel model = new ScriptedModel();
        model.enqueue(List.of(ChatResponse.builder()
            .id("chatcmpl-write")
            .content(List.<ContentBlock>of(ToolUseBlock.builder()
                .id("call_write")
                .name("create_refund")
                .input(ARGUMENTS)
                .build()))
            .finishReason("tool_calls")
            .build()));
        model.enqueue(List.of(textChunk("Refund done")));
        return model;
    }

    private static ChatResponse textChunk(String text) {
        return ChatResponse.builder()
            .id("chatcmpl-final")
            .content(List.of(TextBlock.builder().text(text).build()))
            .finishReason("stop")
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

    private static String toolResultText(List<Msg> messages) {
        return messages.stream()
            .filter(message -> message.getRole() == MsgRole.TOOL)
            .flatMap(message -> message.getContent().stream())
            .filter(ToolResultBlock.class::isInstance)
            .map(ToolResultBlock.class::cast)
            .flatMap(result -> result.getOutput().stream())
            .filter(TextBlock.class::isInstance)
            .map(TextBlock.class::cast)
            .map(TextBlock::getText)
            .collect(Collectors.joining());
    }

    private static final class RecordingGate implements ToolApprovalGate {

        private final ToolApprovalStatus status;
        private final AtomicReference<String> requestedApprovalId = new AtomicReference<>();
        private final AtomicReference<String> completed = new AtomicReference<>();

        private RecordingGate(ToolApprovalStatus status) {
            this.status = status;
        }

        @Override
        public ToolApproval requestApproval(ToolInvocation invocation) {
            requestedApprovalId.set("apr_test");
            return new ToolApproval(
                "apr_test",
                invocation.context().runId(),
                invocation.callId(),
                invocation.toolName(),
                invocation.arguments(),
                status,
                Instant.now(),
                status == ToolApprovalStatus.PENDING ? null : Instant.now(),
                status == ToolApprovalStatus.APPROVED || status == ToolApprovalStatus.REJECTED
                    ? "alice" : null,
                null,
                null
            );
        }

        @Override
        public void complete(String approvalId, boolean success) {
            completed.set(approvalId + ":" + success);
        }
    }

    private static final class ScriptedModel implements Model {

        private final Deque<List<ChatResponse>> turns = new ArrayDeque<>();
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
            lastMessages = List.copyOf(messages);
            List<ChatResponse> turn = turns.poll();
            return turn == null
                ? Flux.error(new IllegalStateException("script exhausted"))
                : Flux.fromIterable(turn);
        }

        @Override
        public String getModelName() {
            return "scripted-write-model";
        }
    }
}
