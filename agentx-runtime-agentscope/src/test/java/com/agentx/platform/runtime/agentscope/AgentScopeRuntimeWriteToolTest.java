package com.agentx.platform.runtime.agentscope;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ApprovalCheckpoint;
import com.agentx.platform.core.approval.ApprovalCheckpointStatus;
import com.agentx.platform.core.approval.ApprovalCheckpointStore;
import com.agentx.platform.core.approval.ApprovalSuspensionService;
import com.agentx.platform.core.approval.ToolApprovalGate;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.execution.WriteExecutionLedger;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.execution.WriteExecutionStatus;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolFailureKind;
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
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Optional;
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
        WriteExecutionLedger ledger = WriteExecutionLedger.inMemory();
        WriteTool writeTool = writeTool(invocation -> {
            invocations.incrementAndGet();
            received.set(invocation);
            return ToolResult.success("refunded");
        });
        RecordingGate gate = new RecordingGate(ToolApprovalStatus.APPROVED);
        ScriptedModel model = modelWithToolThenAnswer();
        AgentScopeRuntime runtime = runtime(model, writeTool, gate, ledger);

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
        WriteExecutionRecord execution =
            ledger.findByApprovalId("apr_test").orElseThrow();
        assertEquals(WriteExecutionStatus.SUCCEEDED, execution.status());
        assertEquals(1, execution.attemptCount());
        assertEquals("apr_test", execution.idempotencyKey());
        assertTrue(execution.receiptDigest().startsWith("sha256:"));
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

    @Test
    void timedOutWriteIsRecordedOnceAsUnknownOutcomeWithoutAutomaticRetry() {
        AtomicInteger invocations = new AtomicInteger();
        WriteTool writeTool = writeTool(invocation -> {
            invocations.incrementAndGet();
            return ToolResult.unknownOutcome(
                ToolFailureKind.TIMEOUT, "HTTP tool request timed out");
        });
        RecordingGate gate = new RecordingGate(ToolApprovalStatus.APPROVED);
        WriteExecutionLedger ledger = WriteExecutionLedger.inMemory();
        ScriptedModel model = modelWithToolThenAnswer();

        List<RuntimeOutput> outputs = runtime(model, writeTool, gate, ledger)
            .stream(REQUEST)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals(1, invocations.get());
        WriteExecutionRecord execution = ledger.findByApprovalId("apr_test").orElseThrow();
        assertEquals(WriteExecutionStatus.UNKNOWN_OUTCOME, execution.status());
        assertEquals(ToolFailureKind.TIMEOUT, execution.failureClass());
        assertEquals(1, execution.attemptCount());
        assertEquals(null, gate.completed.get(),
            "an unknown outcome must not mark the approval FAILED");
        String toolText = toolResultText(model.lastMessages);
        assertTrue(toolText.contains("outcome is unknown"), toolText);
        assertTrue(toolText.contains("do not retry"), toolText);
        assertTrue(outputs.stream().anyMatch(RuntimeOutput.ToolCallFailed.class::isInstance));
    }

    @Test
    void thrownIoFailureIsRecordedAsUnknownOutcomeWithExactlyOneInvocation() {
        AtomicInteger invocations = new AtomicInteger();
        WriteTool writeTool = writeTool(invocation -> {
            invocations.incrementAndGet();
            throw new IllegalStateException("connection reset while reading receipt");
        });
        RecordingGate gate = new RecordingGate(ToolApprovalStatus.APPROVED);
        WriteExecutionLedger ledger = WriteExecutionLedger.inMemory();
        ScriptedModel model = modelWithToolThenAnswer();

        List<RuntimeOutput> outputs = runtime(model, writeTool, gate, ledger)
            .stream(REQUEST)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals(1, invocations.get());
        WriteExecutionRecord execution = ledger.findByApprovalId("apr_test").orElseThrow();
        assertEquals(WriteExecutionStatus.UNKNOWN_OUTCOME, execution.status());
        assertEquals(ToolFailureKind.EXECUTION_ERROR, execution.failureClass());
        assertEquals(1, execution.attemptCount());
        assertEquals(null, gate.completed.get());
        assertTrue(toolResultText(model.lastMessages).contains("do not retry"));
        assertTrue(outputs.stream().anyMatch(RuntimeOutput.ToolCallFailed.class::isInstance));
    }

    @Test
    void existingExecutionPreventsASecondInvocationOfTheSameApproval() {
        AtomicInteger invocations = new AtomicInteger();
        WriteTool writeTool = writeTool(invocation -> {
            invocations.incrementAndGet();
            return ToolResult.success("should-not-happen");
        });
        RecordingGate gate = new RecordingGate(ToolApprovalStatus.APPROVED);
        WriteExecutionLedger ledger = WriteExecutionLedger.inMemory();
        ToolInvocation invocation = new ToolInvocation(
            "call_write", "create_refund", ARGUMENTS,
            new com.agentx.platform.core.tool.ToolInvocationContext(
                "run_write", "sess_write", "tenant-a", "workspace-1",
                "alice", "agent-1"),
            "apr_test");
        ledger.begin(gate.requestApproval(invocation), invocation).orElseThrow();
        ScriptedModel model = modelWithToolThenAnswer();

        List<RuntimeOutput> outputs = runtime(model, writeTool, gate, ledger)
            .stream(REQUEST)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals(0, invocations.get());
        assertEquals(1, ledger.findByApprovalId("apr_test").orElseThrow().attemptCount());
        assertTrue(toolResultText(model.lastMessages).contains("execution already exists"));
        assertTrue(outputs.stream().anyMatch(RuntimeOutput.ToolCallFailed.class::isInstance));
    }

    @Test
    void durableApprovalSuspendsWithoutExecutingAndResumeCallsTheWriteExactlyOnce() {
        AtomicInteger invocations = new AtomicInteger();
        WriteTool writeTool = writeTool(invocation -> {
            invocations.incrementAndGet();
            return ToolResult.success("refunded");
        });
        DurableGate gate = new DurableGate();
        WriteExecutionLedger ledger = WriteExecutionLedger.inMemory();
        RecordingCheckpointStore checkpoints = new RecordingCheckpointStore();
        Instant now = Instant.parse("2026-12-29T00:00:00Z");
        ApprovalSuspensionService suspension = new ApprovalSuspensionService(
            checkpoints, Clock.fixed(now, ZoneOffset.UTC));
        ScriptedModel model = modelWithToolThenAnswer();
        AgentScopeRuntime runtime = new AgentScopeRuntime(
            model, "Use tools carefully.", 4, 1,
            ReadOnlyToolProvider.none(), request -> List.of(writeTool),
            gate, ledger, true, suspension);

        List<RuntimeOutput> suspendedOutputs = runtime.stream(REQUEST)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals(0, invocations.get(), "a suspended write must not execute");
        assertTrue(suspendedOutputs.stream()
            .anyMatch(RuntimeOutput.ApprovalSuspended.class::isInstance));
        assertEquals(0, text(suspendedOutputs).length());
        ToolApproval pending = gate.current();
        assertEquals(ToolApprovalStatus.PENDING, pending.status());
        ApprovalCheckpoint checkpoint =
            checkpoints.findByApprovalId(pending.approvalId()).orElseThrow();
        assertEquals(ApprovalCheckpointStatus.WAITING_APPROVAL, checkpoint.status());
        assertEquals(pending.toolCallId(), checkpoint.toolCallId());
        assertEquals(pending.toolName(), checkpoint.toolName());
        assertEquals(0, checkpoint.attempts());
        assertTrue(ledger.findByApprovalId(pending.approvalId()).isEmpty());

        ToolApproval approved = gate.approve();
        List<RuntimeOutput> resumed = runtime.resumeApprovedWrite(REQUEST, approved)
            .collectList()
            .block(Duration.ofSeconds(10));

        assertEquals(1, invocations.get());
        assertTrue(resumed.stream().anyMatch(RuntimeOutput.ToolCallCompleted.class::isInstance));
        assertTrue(text(resumed).contains("completed"));
        WriteExecutionRecord execution = ledger.findByApprovalId(approved.approvalId()).orElseThrow();
        assertEquals(WriteExecutionStatus.SUCCEEDED, execution.status());
        assertEquals(1, execution.attemptCount());
        assertEquals("apr_test:true", gate.completed.get());
    }

    private static AgentScopeRuntime runtime(
        ScriptedModel model,
        WriteTool writeTool,
        ToolApprovalGate gate
    ) {
        return runtime(model, writeTool, gate, WriteExecutionLedger.inMemory());
    }

    private static AgentScopeRuntime runtime(
        ScriptedModel model,
        WriteTool writeTool,
        ToolApprovalGate gate,
        WriteExecutionLedger ledger
    ) {
        return new AgentScopeRuntime(
            model,
            "Use tools carefully.",
            4,
            1,
            ReadOnlyToolProvider.none(),
            request -> List.of(writeTool),
            gate,
            ledger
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

    private static final class DurableGate implements ToolApprovalGate {

        private final AtomicReference<ToolApproval> current = new AtomicReference<>();
        private final AtomicReference<String> completed = new AtomicReference<>();

        @Override
        public ToolApproval requestApproval(ToolInvocation invocation) {
            throw new AssertionError("durable mode must not block on approval");
        }

        @Override
        public ToolApproval submitApproval(ToolInvocation invocation) {
            ToolApproval pending = new ToolApproval(
                "apr_test",
                invocation.context().runId(),
                invocation.callId(),
                invocation.toolName(),
                invocation.arguments(),
                ToolApprovalStatus.PENDING,
                Instant.now(),
                null,
                null,
                null,
                null);
            current.set(pending);
            return pending;
        }

        @Override
        public boolean supportsDurableApproval() {
            return true;
        }

        private ToolApproval approve() {
            ToolApproval pending = current.get();
            ToolApproval approved = new ToolApproval(
                pending.approvalId(), pending.runId(), pending.toolCallId(),
                pending.toolName(), pending.arguments(), ToolApprovalStatus.APPROVED,
                pending.createdAt(), Instant.now(), "carol", null, null);
            current.set(approved);
            return approved;
        }

        private ToolApproval current() {
            return current.get();
        }

        @Override
        public void complete(String approvalId, boolean success) {
            completed.set(approvalId + ":" + success);
        }
    }

    private static final class RecordingCheckpointStore implements ApprovalCheckpointStore {

        private final Map<String, ApprovalCheckpoint> byId = new LinkedHashMap<>();

        @Override
        public void createWaiting(ApprovalCheckpoint checkpoint) {
            byId.put(checkpoint.checkpointId(), checkpoint);
        }

        @Override
        public Optional<ApprovalCheckpoint> findById(String checkpointId) {
            return Optional.ofNullable(byId.get(checkpointId));
        }

        @Override
        public Optional<ApprovalCheckpoint> findByApprovalId(String approvalId) {
            return byId.values().stream()
                .filter(checkpoint -> checkpoint.approvalId().equals(approvalId))
                .findFirst();
        }

        @Override
        public java.util.List<ApprovalCheckpoint> findResumable(Instant now, int limit) {
            return java.util.List.of();
        }

        @Override
        public Optional<ApprovalCheckpoint> claimResumable(
            String checkpointId,
            String workerId,
            Instant now,
            Instant runLeaseExpiresAt
        ) {
            return Optional.empty();
        }

        @Override
        public ApprovalCheckpoint complete(
            String checkpointId,
            String confirmedResultDigest,
            Instant completedAt
        ) {
            return byId.get(checkpointId);
        }

        @Override
        public ApprovalCheckpoint cancel(String checkpointId, Instant cancelledAt) {
            return byId.get(checkpointId);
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
