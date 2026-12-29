package com.agentx.platform.runtime.agentscope;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ApprovalSuspensionService;
import com.agentx.platform.core.approval.ToolApprovalGate;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.execution.WriteExecutionLedger;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.execution.WriteExecutionStatus;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.ConversationRole;
import com.agentx.platform.core.runtime.ConversationTurn;
import com.agentx.platform.core.runtime.ModelUsage;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.core.tool.ReadOnlyTool;
import com.agentx.platform.core.tool.ReadOnlyToolProvider;
import com.agentx.platform.core.tool.RetrievalCitationSource;
import com.agentx.platform.core.tool.ToolDescriptor;
import com.agentx.platform.core.tool.ToolFailureKind;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.core.tool.WriteTool;
import com.agentx.platform.core.tool.WriteToolProvider;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ExceedMaxItersEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * AgentScope ReActAgent adapter.
 *
 * <p>The platform always sees its own {@link RuntimeOutput} values. AgentScope
 * events, state and message classes do not cross this class. A fresh agent is
 * created per subscription because AgentScope agents hold per-conversation
 * state; the configured {@link Model} instance is shared. A fresh Toolkit is
 * built from the host-authorized read-only tools for each run.</p>
 */
public final class AgentScopeRuntime implements AgentRuntime {

    private static final Logger log = LoggerFactory.getLogger(AgentScopeRuntime.class);
    private static final int MAX_TOOLS = 64;

    private final ModelRegistry models;
    private final String systemPrompt;
    private final ReadOnlyToolProvider tools;
    private final WriteToolProvider writeTools;
    private final ToolApprovalGate approvals;
    private final WriteExecutionLedger executions;
    private final boolean durableApprovals;
    private final ApprovalSuspensionService suspensions;
    private final Map<String, ActiveCall> activeCalls = new ConcurrentHashMap<>();

    public AgentScopeRuntime(Model model, String systemPrompt, int maxIters) {
        this(model, systemPrompt, maxIters, 1);
    }

    public AgentScopeRuntime(Model model, String systemPrompt, int maxIters, int maxRetries) {
        this(model, systemPrompt, maxIters, maxRetries, ReadOnlyToolProvider.none());
    }

    public AgentScopeRuntime(
        Model model,
        String systemPrompt,
        int maxIters,
        int maxRetries,
        ReadOnlyToolProvider tools
    ) {
        this(model, systemPrompt, maxIters, maxRetries, tools,
            WriteToolProvider.none(), ToolApprovalGate.denyAll());
    }

    public AgentScopeRuntime(
        Model model,
        String systemPrompt,
        int maxIters,
        int maxRetries,
        ReadOnlyToolProvider tools,
        WriteToolProvider writeTools,
        ToolApprovalGate approvals
    ) {
        this(model, systemPrompt, maxIters, maxRetries, tools, writeTools, approvals,
            WriteExecutionLedger.inMemory());
    }

    public AgentScopeRuntime(
        Model model,
        String systemPrompt,
        int maxIters,
        int maxRetries,
        ReadOnlyToolProvider tools,
        WriteToolProvider writeTools,
        ToolApprovalGate approvals,
        WriteExecutionLedger executions
    ) {
        this(model, systemPrompt, maxIters, maxRetries, tools, writeTools, approvals,
            executions, false, null);
    }

    public AgentScopeRuntime(
        Model model,
        String systemPrompt,
        int maxIters,
        int maxRetries,
        ReadOnlyToolProvider tools,
        WriteToolProvider writeTools,
        ToolApprovalGate approvals,
        WriteExecutionLedger executions,
        boolean durableApprovals,
        ApprovalSuspensionService suspensions
    ) {
        this(ModelRegistry.single(model, maxIters, maxRetries), systemPrompt,
            tools, writeTools, approvals, executions, durableApprovals, suspensions);
    }

    public AgentScopeRuntime(
        ModelRegistry models,
        String systemPrompt,
        ReadOnlyToolProvider tools,
        WriteToolProvider writeTools,
        ToolApprovalGate approvals,
        WriteExecutionLedger executions,
        boolean durableApprovals,
        ApprovalSuspensionService suspensions
    ) {
        this.models = Objects.requireNonNull(models, "models");
        this.tools = Objects.requireNonNull(tools, "tools");
        this.writeTools = Objects.requireNonNull(writeTools, "writeTools");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.executions = Objects.requireNonNull(executions, "executions");
        this.durableApprovals = durableApprovals;
        this.suspensions = suspensions;
        if (durableApprovals
            && (!approvals.supportsDurableApproval() || suspensions == null)) {
            throw new IllegalArgumentException(
                "Durable approvals require a submitting approval gate and checkpoint service");
        }
        if (systemPrompt == null || systemPrompt.isBlank()) {
            throw new IllegalArgumentException("systemPrompt must not be blank");
        }
        this.systemPrompt = systemPrompt;
    }

    @Override
    public Flux<RuntimeOutput> stream(RuntimeRequest request) {
        return Flux.defer(() -> {
            ModelRegistry.Registration registration = models.require(
                request.agentConfig() == null ? null : request.agentConfig().modelRef());
            List<ReadOnlyTool> allowedTools = tools.toolsFor(request);
            List<WriteTool> allowedWriteTools = writeTools.toolsFor(request);
            AtomicReference<SuspendedApproval> suspension = new AtomicReference<>();
            Map<String, List<RetrievalCitation>> retrievalByCallId =
                new ConcurrentHashMap<>();
            ToolSetup setup = toolSetup(
                allowedTools == null ? List.of() : allowedTools,
                allowedWriteTools == null ? List.of() : allowedWriteTools,
                request,
                suspension,
                retrievalByCallId
            );
            String effectiveSystemPrompt = request.agentConfig() == null
                ? systemPrompt
                : request.agentConfig().systemPrompt();
            ReActAgent.Builder builder = ReActAgent.builder()
                .name("agentx-assistant")
                .description("AgentX Platform runtime")
                .sysPrompt(effectiveSystemPrompt)
                .model(registration.model())
                .maxIters(registration.maxIters())
                .maxRetries(registration.maxRetries());
            if (!setup.toolNames().isEmpty()) {
                builder.toolkit(setup.toolkit());
            }
            ReActAgent agent = builder.build();
            RuntimeContext context = RuntimeContext.builder()
                .sessionId(request.sessionId())
                .userId(request.tenantId() + ":" + request.externalUserId())
                .put("agentx.runId", request.runId())
                .put("agentx.tenantId", request.tenantId())
                .put("agentx.workspaceId", request.workspaceId())
                .put("agentx.agentId", request.agentId())
                .build();

            AtomicBoolean sawDelta = new AtomicBoolean(false);
            AtomicBoolean suspendedEmitted = new AtomicBoolean(false);
            AtomicReference<String> finalText = new AtomicReference<>();
            List<Msg> inputMessages = new ArrayList<>(request.history().size() + 1);
            for (ConversationTurn turn : request.history()) {
                inputMessages.add(turn.role() == ConversationRole.USER
                    ? new UserMessage(turn.text())
                    : new AssistantMessage(turn.text()));
            }
            inputMessages.add(new UserMessage(request.input()));
            Flux<RuntimeOutput> events = agent
                .streamEvents(inputMessages, context)
                .concatMap(event -> {
                    if (event instanceof TextBlockDeltaEvent delta) {
                        String text = delta.getDelta();
                        if (text != null && !text.isEmpty()) {
                            sawDelta.set(true);
                            return Flux.just(new RuntimeOutput.TextDelta(text));
                        }
                        return Flux.empty();
                    } else if (event instanceof AgentResultEvent result) {
                        Msg message = result.getResult();
                        if (message != null) {
                            finalText.set(message.getTextContent());
                        }
                        return Flux.empty();
                    } else if (event instanceof ExceedMaxItersEvent) {
                        return Flux.error(
                            new IllegalStateException("AgentScope exceeded max iterations"));
                    } else if (event instanceof ModelCallEndEvent usageEvent) {
                        ChatUsage usage = usageEvent.getUsage();
                        if (usage != null) {
                            return Flux.just(new ModelUsage(
                                usageEvent.getReplyId() == null ? "" : usageEvent.getReplyId(),
                                registration.model().getModelName() == null
                                    ? ""
                                    : registration.model().getModelName(),
                                Math.max(0, usage.getInputTokens()),
                                Math.max(0, usage.getOutputTokens()),
                                Math.max(0, usage.getCachedTokens()),
                                Math.max(0, usage.getCacheCreationTokens()),
                                Math.max(0, usage.getReasoningTokens()),
                                Math.max(0, usage.getToolUsePromptTokens()),
                                Math.max(0, usage.getTotalTokens()),
                                Double.isFinite(usage.getTime()) ? Math.max(0, usage.getTime()) : 0
                            ));
                        }
                        return Flux.empty();
                    } else if (event instanceof ToolCallStartEvent tool
                        && setup.toolNames().contains(tool.getToolCallName())) {
                        return Flux.just(new RuntimeOutput.ToolCallStarted(
                            tool.getToolCallId(), tool.getToolCallName()));
                    } else if (event instanceof ToolResultEndEvent result
                        && setup.toolNames().contains(result.getToolCallName())) {
                        SuspendedApproval suspended = suspension.get();
                        if (suspended != null
                            && suspended.toolCallId().equals(result.getToolCallId())) {
                            if (suspendedEmitted.compareAndSet(false, true)) {
                                return Flux.just(new RuntimeOutput.ApprovalSuspended(
                                    suspended.approvalId(),
                                    suspended.toolCallId(),
                                    suspended.toolName()));
                            }
                            return Flux.empty();
                        }
                        List<RetrievalCitation> citations =
                            retrievalByCallId.remove(result.getToolCallId());
                        List<RuntimeOutput> outputs = new ArrayList<>();
                        if (citations != null) {
                            outputs.add(new RuntimeOutput.RetrievalCompleted(
                                result.getToolCallId(), citations));
                        }
                        if (result.getState() == ToolResultState.SUCCESS) {
                            outputs.add(new RuntimeOutput.ToolCallCompleted(
                                result.getToolCallId(), result.getToolCallName()));
                        } else {
                            outputs.add(new RuntimeOutput.ToolCallFailed(
                                result.getToolCallId(), result.getToolCallName()));
                        }
                        return Flux.fromIterable(outputs);
                    }
                    return Flux.empty();
                })
                .takeUntil(
                    output -> output instanceof RuntimeOutput.ApprovalSuspended);

            // A non-streaming or partially streaming provider may expose only the
            // final AgentResultEvent. Emit it only when no text delta was seen.
            Flux<RuntimeOutput> fallback = Flux.defer(() -> {
                SuspendedApproval suspended = suspension.get();
                if (suspended != null) {
                    if (suspendedEmitted.compareAndSet(false, true)) {
                        return Flux.just(new RuntimeOutput.ApprovalSuspended(
                            suspended.approvalId(),
                            suspended.toolCallId(),
                            suspended.toolName()));
                    }
                    return Flux.empty();
                }
                if (sawDelta.get()) {
                    return Flux.empty();
                }
                String text = finalText.get();
                return text == null || text.isEmpty()
                    ? Flux.empty()
                    : Flux.just(new RuntimeOutput.TextDelta(text));
            });
            ActiveCall active = new ActiveCall(agent, context);
            return Flux.<RuntimeOutput>defer(() -> {
                    if (activeCalls.putIfAbsent(request.runId(), active) != null) {
                        return Flux.error(new IllegalStateException("Run is already active in this runtime"));
                    }
                    return events.concatWith(fallback);
                })
                .doFinally(signal -> {
                    activeCalls.remove(request.runId(), active);
                    agent.close();
                });
        });
    }

    /**
     * Signals AgentScope's per-session InterruptControl in addition to Reactor
     * subscription disposal, so non-streaming inner loops also stop promptly.
     */
    @Override
    public void interrupt(String runId) {
        ActiveCall active = activeCalls.get(runId);
        if (active == null) {
            return;
        }
        try {
            active.agent().interrupt(active.context());
        } catch (RuntimeException failure) {
            log.warn("AgentScope interrupt failed for run {} ({})",
                runId, failure.getClass().getSimpleName());
        }
    }

    @Override
    public Flux<RuntimeOutput> resumeApprovedWrite(
        RuntimeRequest request,
        ToolApproval approval
    ) {
        return Flux.defer(() -> {
            if (approval.status() != ToolApprovalStatus.APPROVED) {
                return Flux.error(new IllegalStateException(
                    "Approved write continuation requires an APPROVED approval"));
            }
            List<WriteTool> allowed = writeTools.toolsFor(request);
            WriteTool tool = (allowed == null ? List.<WriteTool>of() : allowed).stream()
                .filter(candidate -> candidate != null
                    && candidate.descriptor() != null
                    && approval.toolName().equals(candidate.descriptor().name()))
                .findFirst()
                .orElse(null);
            if (tool == null) {
                return Flux.error(new IllegalStateException(
                    "Approved write tool is not available for continuation"));
            }
            ToolInvocationContext invocationContext = new ToolInvocationContext(
                request.runId(),
                request.sessionId(),
                request.tenantId(),
                request.workspaceId(),
                request.externalUserId(),
                request.agentId(),
                request.roles()
            );
            ToolInvocation invocation = new ToolInvocation(
                approval.toolCallId(),
                approval.toolName(),
                approval.arguments(),
                invocationContext,
                approval.approvalId()
            );
            executeApprovedWrite(tool, approval, invocation);
            WriteExecutionStatus status = executions
                .findByApprovalId(approval.approvalId())
                .map(WriteExecutionRecord::status)
                .orElse(null);
            List<RuntimeOutput> outputs = new ArrayList<>(2);
            boolean succeeded = status == WriteExecutionStatus.SUCCEEDED
                || status == WriteExecutionStatus.RESOLVED_SUCCEEDED;
            outputs.add(succeeded
                ? new RuntimeOutput.ToolCallCompleted(approval.toolCallId(), approval.toolName())
                : new RuntimeOutput.ToolCallFailed(approval.toolCallId(), approval.toolName()));
            outputs.add(new RuntimeOutput.TextDelta(continuationSummary(
                approval.toolName(), status, executions, approval.approvalId())));
            return Flux.fromIterable(outputs);
        });
    }

    private static String continuationSummary(
        String toolName,
        WriteExecutionStatus status,
        WriteExecutionLedger executions,
        String approvalId
    ) {
        String executionId = executions.findByApprovalId(approvalId)
            .map(WriteExecutionRecord::executionId)
            .orElse("unknown");
        if (status == WriteExecutionStatus.SUCCEEDED
            || status == WriteExecutionStatus.RESOLVED_SUCCEEDED) {
            return "Approved write tool " + toolName + " completed (execution "
                + executionId + ").";
        }
        if (status == WriteExecutionStatus.UNKNOWN_OUTCOME
            || status == WriteExecutionStatus.EXECUTING) {
            return "Approved write tool " + toolName
                + " has an unknown outcome and requires manual reconciliation (execution "
                + executionId + ").";
        }
        if (status == WriteExecutionStatus.FAILED
            || status == WriteExecutionStatus.RESOLVED_FAILED) {
            return "Approved write tool " + toolName + " reported a definitive failure (execution "
                + executionId + ").";
        }
        return "Approved write tool " + toolName + " was not executed (execution "
            + executionId + ").";
    }

    private record ActiveCall(ReActAgent agent, RuntimeContext context) {
    }

    private record SuspendedApproval(
        String approvalId,
        String toolCallId,
        String toolName
    ) {
    }

    private ToolSetup toolSetup(
        List<ReadOnlyTool> allowedTools,
        List<WriteTool> allowedWriteTools,
        RuntimeRequest request,
        AtomicReference<SuspendedApproval> suspension,
        Map<String, List<RetrievalCitation>> retrievalByCallId
    ) {
        if (allowedTools.size() + allowedWriteTools.size() > MAX_TOOLS) {
            throw new IllegalArgumentException("At most " + MAX_TOOLS + " tools may be exposed to one run");
        }
        if (allowedTools.isEmpty() && allowedWriteTools.isEmpty()) {
            return new ToolSetup(null, Set.of());
        }
        Toolkit toolkit = new Toolkit();
        Set<String> names = new LinkedHashSet<>();
        ToolInvocationContext invocationContext = new ToolInvocationContext(
            request.runId(),
            request.sessionId(),
            request.tenantId(),
            request.workspaceId(),
            request.externalUserId(),
            request.agentId(),
            request.roles()
        );
        for (ReadOnlyTool tool : allowedTools) {
            Objects.requireNonNull(tool, "tool");
            ToolDescriptor descriptor = Objects.requireNonNull(tool.descriptor(), "tool descriptor");
            if (!names.add(descriptor.name())) {
                throw new IllegalArgumentException("Duplicate tool name: " + descriptor.name());
            }
            toolkit.registerAgentTool(bridge(
                tool, descriptor, invocationContext, retrievalByCallId));
        }
        for (WriteTool tool : allowedWriteTools) {
            Objects.requireNonNull(tool, "write tool");
            ToolDescriptor descriptor = Objects.requireNonNull(tool.descriptor(), "write tool descriptor");
            if (!names.add(descriptor.name())) {
                throw new IllegalArgumentException("Duplicate tool name: " + descriptor.name());
            }
            toolkit.registerAgentTool(writeBridge(
                tool, descriptor, invocationContext, request, suspension));
        }
        return new ToolSetup(toolkit, Set.copyOf(names));
    }

    private AgentTool bridge(
        ReadOnlyTool tool,
        ToolDescriptor descriptor,
        ToolInvocationContext invocationContext,
        Map<String, List<RetrievalCitation>> retrievalByCallId
    ) {
        return new AgentTool() {
            @Override
            public String getName() {
                return descriptor.name();
            }

            @Override
            public String getDescription() {
                return descriptor.description();
            }

            @Override
            public Map<String, Object> getParameters() {
                return descriptor.inputSchema();
            }

            @Override
            public Boolean getStrict() {
                return Boolean.FALSE;
            }

            @Override
            public boolean isReadOnly() {
                return true;
            }

            @Override
            public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
                ToolUseBlock call = param.getToolUseBlock();
                String callId = call == null || call.getId() == null ? "" : call.getId();
                Map<String, Object> arguments = param.getInput();
                if (arguments == null && call != null) {
                    arguments = call.getInput();
                }
                ToolInvocation invocation = new ToolInvocation(
                    callId,
                    descriptor.name(),
                    arguments == null ? Map.of() : new LinkedHashMap<>(arguments),
                    invocationContext
                );
            return interruptibleCall(() -> {
                ToolResultBlock block = invoke(tool, invocation);
                if (tool instanceof RetrievalCitationSource source) {
                    List<RetrievalCitation> citations =
                        source.drainCitations(invocation.callId());
                    if (citations != null) {
                        retrievalByCallId.put(invocation.callId(), citations);
                    }
                }
                return block;
            });
            }
        };
    }

    private AgentTool writeBridge(
        WriteTool tool,
        ToolDescriptor descriptor,
        ToolInvocationContext invocationContext,
        RuntimeRequest request,
        AtomicReference<SuspendedApproval> suspension
    ) {
        return new AgentTool() {
            @Override
            public String getName() {
                return descriptor.name();
            }

            @Override
            public String getDescription() {
                return descriptor.description();
            }

            @Override
            public Map<String, Object> getParameters() {
                return descriptor.inputSchema();
            }

            @Override
            public Boolean getStrict() {
                return Boolean.FALSE;
            }

            @Override
            public boolean isReadOnly() {
                return false;
            }

            @Override
            public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
                ToolUseBlock call = param.getToolUseBlock();
                String callId = call == null || call.getId() == null ? "" : call.getId();
                Map<String, Object> arguments = param.getInput();
                if (arguments == null && call != null) {
                    arguments = call.getInput();
                }
                ToolInvocation invocation = new ToolInvocation(
                    callId,
                    descriptor.name(),
                    arguments == null ? Map.of() : new LinkedHashMap<>(arguments),
                    invocationContext
                );
                return interruptibleCall(() -> invokeWrite(
                    tool, invocation, request, suspension));
            }
        };
    }

    /**
     * Runs blocking tool work on boundedElastic while linking Reactor
     * cancellation to FutureTask cancellation, so disposing the subscription
     * interrupts the thread executing the tool instead of merely dropping its
     * eventual result.
     */
    private <T> Mono<T> interruptibleCall(Callable<T> work) {
        return Mono.create(sink -> {
            FutureTask<Void> task = new FutureTask<>(() -> {
                try {
                    sink.success(work.call());
                } catch (Exception failure) {
                    sink.error(failure);
                }
                return null;
            });
            Disposable scheduled = Schedulers.boundedElastic().schedule(task);
            sink.onDispose(() -> {
                task.cancel(true);
                scheduled.dispose();
            });
        });
    }

    private ToolResultBlock invoke(ReadOnlyTool tool, ToolInvocation invocation) {
        ToolResult result;
        try {
            result = tool.invoke(invocation);
            if (result == null) {
                log.warn("Read-only tool {} returned null for run {}",
                    invocation.toolName(), invocation.context().runId());
                result = ToolResult.failure("Tool execution failed");
            }
        } catch (RuntimeException failure) {
            log.warn("Read-only tool {} failed for run {} ({})",
                invocation.toolName(),
                invocation.context().runId(),
                failure.getClass().getSimpleName());
            result = ToolResult.failure("Tool execution failed");
        }
        return resultBlock(invocation, result);
    }

    private ToolResultBlock invokeWrite(
        WriteTool tool,
        ToolInvocation invocation,
        RuntimeRequest request,
        AtomicReference<SuspendedApproval> suspension
    ) {
        if (durableApprovals) {
            ToolApproval pending;
            try {
                pending = approvals.submitApproval(invocation);
            } catch (RuntimeException failure) {
                log.warn("Write tool {} approval is unavailable for run {} ({})",
                    invocation.toolName(), invocation.context().runId(),
                    failure.getClass().getSimpleName());
                return resultBlock(invocation, ToolResult.failure(
                    "Write tool was not executed because approval is unavailable"));
            }
            try {
                suspensions.suspend(request, pending);
                suspension.set(new SuspendedApproval(
                    pending.approvalId(), pending.toolCallId(), pending.toolName()));
            } catch (RuntimeException failure) {
                log.warn("Write tool {} approval suspension failed for run {} ({})",
                    invocation.toolName(), invocation.context().runId(),
                    failure.getClass().getSimpleName());
                return resultBlock(invocation, ToolResult.failure(
                    "Write tool was not executed because approval suspension failed"));
            }
            return resultBlock(invocation, ToolResult.failure(
                "Write tool is waiting for approval."));
        }

        ToolApproval approval;
        try {
            approval = approvals.requestApproval(invocation);
        } catch (RuntimeException failure) {
            log.warn("Write tool {} approval is unavailable for run {} ({})",
                invocation.toolName(), invocation.context().runId(),
                failure.getClass().getSimpleName());
            return resultBlock(invocation, ToolResult.failure(
                "Write tool was not executed because approval is unavailable"));
        }
        if (approval == null || approval.status() != ToolApprovalStatus.APPROVED) {
            String message = approvalFailureMessage(approval == null ? null : approval.status());
            return resultBlock(invocation, ToolResult.failure(message));
        }
        return resultBlock(invocation, executeApprovedWrite(tool, approval, invocation));
    }

    private ToolResult executeApprovedWrite(
        WriteTool tool,
        ToolApproval approval,
        ToolInvocation invocation
    ) {
        if (Thread.currentThread().isInterrupted()) {
            // Approved but not started: leave APPROVED for reconciliation rather
            // than recording FAILED (which implies execution was attempted).
            return ToolResult.failure("Write tool was cancelled before it started.");
        }

        ToolInvocation approvedInvocation = invocation.withIdempotencyKey(approval.approvalId());
        WriteExecutionRecord execution;
        try {
            var begun = executions.begin(approval, invocation);
            if (begun.isEmpty()) {
                // Exactly one execution attempt may own this approval. Never
                // call the write tool for an existing execution record.
                return ToolResult.failure(
                    "Write tool was not executed because an execution already exists for this approval");
            }
            execution = begun.get();
        } catch (RuntimeException failure) {
            log.warn("Write tool {} execution ledger is unavailable for run {} ({})",
                invocation.toolName(), invocation.context().runId(),
                failure.getClass().getSimpleName());
            return ToolResult.failure(
                "Write tool was not executed because its execution ledger is unavailable");
        }

        ToolResult result;
        try {
            result = tool.invoke(approvedInvocation);
            if (result == null) {
                log.warn("Write tool {} returned no receipt for run {}",
                    invocation.toolName(), invocation.context().runId());
                result = ToolResult.unknownOutcome(
                    ToolFailureKind.INVALID_RESPONSE, "Write tool returned no receipt");
            }
        } catch (RuntimeException failure) {
            log.warn("Write tool {} failed for run {} ({})",
                invocation.toolName(), invocation.context().runId(),
                failure.getClass().getSimpleName());
            try {
                executions.finishUnknown(
                    execution.executionId(), ToolFailureKind.EXECUTION_ERROR, null);
            } catch (RuntimeException ledgerFailure) {
                // The side effect may have happened. Never imply failure that
                // would let the model retry; leave the ledger for reconciliation.
                log.warn("Write tool {} unknown outcome could not be recorded for run {} ({})",
                    invocation.toolName(), invocation.context().runId(),
                    ledgerFailure.getClass().getSimpleName());
            }
            return unknownOutcomeResult();
        }

        WriteExecutionRecord settled;
        try {
            settled = executions.finish(execution.executionId(), result);
        } catch (RuntimeException ledgerFailure) {
            // The side effect may already have happened. A successful call must
            // stay successful; any other result is conservatively unknown so
            // the model is told not to retry.
            log.warn("Write tool {} outcome could not be recorded for run {} ({})",
                invocation.toolName(), invocation.context().runId(),
                ledgerFailure.getClass().getSimpleName());
            return result.success() ? result : unknownOutcomeResult();
        }

        if (settled.status() != WriteExecutionStatus.UNKNOWN_OUTCOME) {
            try {
                approvals.complete(
                    approval.approvalId(), settled.status() == WriteExecutionStatus.SUCCEEDED);
            } catch (RuntimeException failure) {
                // The ledger is authoritative for execution state. Do not turn
                // a completed side effect into a model-visible failure.
                log.warn("Write tool {} approval completion could not be recorded for run {} ({})",
                    invocation.toolName(), invocation.context().runId(),
                    failure.getClass().getSimpleName());
            }
        }
        if (settled.status() == WriteExecutionStatus.UNKNOWN_OUTCOME) {
            return unknownOutcomeResult();
        }
        return result;
    }

    private static ToolResult unknownOutcomeResult() {
        return ToolResult.unknownOutcome(
            ToolFailureKind.EXECUTION_ERROR,
            "Write tool outcome is unknown; do not retry; manual reconciliation is required.");
    }

    private static String approvalFailureMessage(ToolApprovalStatus status) {
        if (status == ToolApprovalStatus.REJECTED) {
            return "Write tool request was rejected by the user.";
        }
        if (status == ToolApprovalStatus.EXPIRED) {
            return "Write tool approval expired.";
        }
        if (status == ToolApprovalStatus.CANCELLED) {
            return "Write tool approval was cancelled.";
        }
        return "Write tool was not approved.";
    }

    private static ToolResultBlock resultBlock(ToolInvocation invocation, ToolResult result) {
        String content = result.content();
        if (!result.success() && content.isBlank()) {
            content = "Tool execution failed";
        }
        return ToolResultBlock.builder()
            .id(invocation.callId())
            .name(invocation.toolName())
            .output(TextBlock.builder().text(content).build())
            .state(result.success() ? ToolResultState.SUCCESS : ToolResultState.ERROR)
            .build();
    }

    private record ToolSetup(Toolkit toolkit, Set<String> toolNames) {
    }
}
