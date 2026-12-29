package com.agentx.platform.server;

import com.agentx.platform.core.approval.ApprovalCheckpoint;
import com.agentx.platform.core.approval.ApprovalCheckpointStatus;
import com.agentx.platform.core.approval.ApprovalCheckpointStore;
import com.agentx.platform.core.approval.ApprovalSuspensionService;
import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalGate;
import com.agentx.platform.core.approval.ToolApprovalService;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.approval.ToolApprovalStore;
import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.execution.WriteExecutionLedger;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.execution.WriteExecutionStatus;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.core.tool.ToolFailureKind;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import com.agentx.platform.core.tool.ToolResult;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real process/context restart rehearsals for durable approval checkpoints.
 * Two Spring contexts with independent H2 connection pools share only the
 * named in-memory database, matching a service restart against one durable DB.
 */
class DurableApprovalRestartTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "durable", "restart", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "durable", "restart", "test", "admin", "key", "0123456789", "abcdef");
    private static final String TENANT = "tenant-durable";
    private static final String WORKSPACE = "workspace-durable";
    private static final String AGENT = "agent-durable";
    private static final String TOOL = "synthetic_write";

    private static final AtomicInteger UPSTREAM_WRITES = new AtomicInteger();
    private static final AtomicBoolean TIMEOUT_MODE = new AtomicBoolean(false);

    @BeforeEach
    void reset() {
        UPSTREAM_WRITES.set(0);
        TIMEOUT_MODE.set(false);
    }

    @Configuration
    @ConditionalOnProperty(name = "agentx.test.durable-runtime", havingValue = "true")
    static class DurableRuntimeConfig {

        @Bean
        @Primary
        AgentRuntime durableTestRuntime(
            ToolApprovalGate gate,
            ApprovalSuspensionService suspension,
            WriteExecutionLedger ledger
        ) {
            return new DurableTestRuntime(
                gate, suspension, ledger, UPSTREAM_WRITES, TIMEOUT_MODE);
        }
    }

    @Test
    void restartThenApproveCompletesRunWithExactlyOneWrite() throws Exception {
        String db = "durable_restart_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + db + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
            + "DB_CLOSE_DELAY=-1";
        RunState state;
        try (ConfigurableApplicationContext first = start(url)) {
            state = startSuspendedRun(first, "run_success_" + db);
            assertEquals(0, UPSTREAM_WRITES.get());
            assertEquals(RunStatus.RUNNING, run(first, state.runId()).status());
            assertEquals(ToolApprovalStatus.PENDING, approval(first, state).status());
            assertEquals(ApprovalCheckpointStatus.WAITING_APPROVAL,
                checkpoint(first, state).status());
        }

        try (ConfigurableApplicationContext second = start(url)) {
            ToolApprovalService approvals = second.getBean(ToolApprovalService.class);
            ToolApproval approved = approvals.decide(
                state.runId(), state.approvalId(), true, "carol", "checked request");
            assertEquals(ToolApprovalStatus.APPROVED, approved.status());
            AgentRun completed = awaitTerminal(second, state.runId(), 15_000);
            assertEquals(RunStatus.SUCCEEDED, completed.status(), completed.error());
            assertTrue(completed.reply().contains("completed"), completed.reply());
            assertEquals(1, UPSTREAM_WRITES.get());
            WriteExecutionRecord execution = second.getBean(WriteExecutionLedger.class)
                .findByApprovalId(state.approvalId()).orElseThrow();
            assertEquals(WriteExecutionStatus.SUCCEEDED, execution.status());
            assertEquals(1, execution.attemptCount());
            ApprovalCheckpoint checkpoint = checkpoint(second, state);
            assertEquals(ApprovalCheckpointStatus.COMPLETED, checkpoint.status());
            assertNotNull(checkpoint.confirmedResultDigest());
            assertEquals(ToolApprovalStatus.EXECUTED,
                approval(second, state).status());
            JdbcTemplate jdbc = second.getBean(JdbcTemplate.class);
            assertEquals(0, (int) jdbc.queryForObject(
                "SELECT COUNT(*) FROM agentx_approval_checkpoint WHERE confirmed_result_digest LIKE '%secret-order%'",
                Integer.class));
            assertEquals(0, (int) jdbc.queryForObject(
                "SELECT COUNT(*) FROM agentx_write_execution WHERE receipt_digest LIKE '%secret-order%'",
                Integer.class));
        }
    }

    @Test
    void restartThenTimeoutDropsReceiptAsUnknownOutcomeAndNeverRetries() throws Exception {
        String db = "durable_timeout_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + db + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
            + "DB_CLOSE_DELAY=-1";
        RunState state;
        try (ConfigurableApplicationContext first = start(url)) {
            state = startSuspendedRun(first, "run_timeout_" + db);
            assertEquals(0, UPSTREAM_WRITES.get());
        }
        TIMEOUT_MODE.set(true);

        try (ConfigurableApplicationContext second = start(url)) {
            ToolApprovalService approvals = second.getBean(ToolApprovalService.class);
            assertEquals(ToolApprovalStatus.APPROVED,
                approvals.decide(state.runId(), state.approvalId(), true, "carol").status());
            AgentRun failed = awaitTerminal(second, state.runId(), 15_000);
            assertEquals(RunStatus.FAILED, failed.status());
            assertEquals("Write outcome is unknown; manual reconciliation is required",
                failed.error());
            assertEquals(1, UPSTREAM_WRITES.get());
            WriteExecutionRecord execution = second.getBean(WriteExecutionLedger.class)
                .findByApprovalId(state.approvalId()).orElseThrow();
            assertEquals(WriteExecutionStatus.UNKNOWN_OUTCOME, execution.status());
            assertEquals(ToolFailureKind.TIMEOUT, execution.failureClass());
            assertEquals(1, execution.attemptCount());
            assertEquals(ApprovalCheckpointStatus.COMPLETED, checkpoint(second, state).status());
            assertEquals(ToolApprovalStatus.APPROVED, approval(second, state).status(),
                "unknown outcome must not be recorded as a failed approval");

            Thread.sleep(500);
            assertEquals(1, UPSTREAM_WRITES.get(),
                "a completed unknown-outcome checkpoint is never automatically retried");
            assertEquals(1, second.getBean(WriteExecutionLedger.class)
                .findByApprovalId(state.approvalId()).orElseThrow().attemptCount());
        }
    }

    @Test
    void twoWorkersRaceForOneApprovedCheckpointAndOnlyOneWrites() throws Exception {
        String db = "durable_race_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + db + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
            + "DB_CLOSE_DELAY=-1";
        RunState state;
        try (ConfigurableApplicationContext setup = start(url)) {
            state = startSuspendedRun(setup, "run_race_" + db);
            assertEquals(0, UPSTREAM_WRITES.get());
        }

        try (ConfigurableApplicationContext firstWorker = start(url);
             ConfigurableApplicationContext secondWorker = start(url)) {
            ToolApprovalService approvals = firstWorker.getBean(ToolApprovalService.class);
            assertEquals(ToolApprovalStatus.APPROVED,
                approvals.decide(state.runId(), state.approvalId(), true, "carol").status());
            AgentRun completed = awaitTerminal(firstWorker, state.runId(), 15_000);
            assertEquals(RunStatus.SUCCEEDED, completed.status(), completed.error());
            Thread.sleep(500);
            assertEquals(1, UPSTREAM_WRITES.get());
            WriteExecutionRecord execution = firstWorker.getBean(WriteExecutionLedger.class)
                .findByApprovalId(state.approvalId()).orElseThrow();
            assertEquals(1, execution.attemptCount());
            ApprovalCheckpoint checkpoint = checkpoint(firstWorker, state);
            assertEquals(ApprovalCheckpointStatus.COMPLETED, checkpoint.status());
            assertEquals(1, checkpoint.attempts());
        }
    }

    @Test
    void resumeFromAlreadySucceededExecutionEmitsMessageDeltaBeforeCompletion() throws Exception {
        String db = "durable_existing_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + db + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
            + "DB_CLOSE_DELAY=-1";
        RunState state;
        try (ConfigurableApplicationContext first = start(url)) {
            state = startSuspendedRun(first, "run_existing_" + db);
            ToolApproval pending = approval(first, state);
            ToolApproval approved = first.getBean(ToolApprovalService.class).decide(
                state.runId(), state.approvalId(), true, "carol", "already applied");
            assertEquals(ToolApprovalStatus.APPROVED, approved.status());
            WriteExecutionLedger ledger = first.getBean(WriteExecutionLedger.class);
            ToolInvocation invocation = new ToolInvocation(
                pending.toolCallId(),
                pending.toolName(),
                pending.arguments(),
                new ToolInvocationContext(
                    state.runId(), "sess", TENANT, WORKSPACE, "alice", AGENT,
                    java.util.Set.of()),
                pending.approvalId());
            WriteExecutionRecord begun = ledger.begin(approved, invocation).orElseThrow();
            ledger.finish(begun.executionId(), ToolResult.success("receipt-ok"));
        }

        try (ConfigurableApplicationContext second = start(url)) {
            AgentRun completed = awaitTerminal(second, state.runId(), 15_000);
            assertEquals(RunStatus.SUCCEEDED, completed.status(), completed.error());
            assertEquals(0, UPSTREAM_WRITES.get(), "must not re-invoke write tool");
            List<RunEvent> events = second.getBean(RunStore.class).eventsAfter(state.runId(), 0);
            int deltaIndex = -1;
            int completedIndex = -1;
            for (int i = 0; i < events.size(); i++) {
                if (RunEventTypes.MESSAGE_DELTA.equals(events.get(i).type())) {
                    deltaIndex = i;
                } else if (RunEventTypes.RUN_COMPLETED.equals(events.get(i).type())) {
                    completedIndex = i;
                }
            }
            assertTrue(deltaIndex >= 0, "expected message.delta when finalizing existing ledger");
            assertTrue(completedIndex > deltaIndex, "message.delta must precede run.completed");
        }
    }

    @Test
    void expiredPendingApprovalAfterRestartFailsRunWithoutCallingTheWriteTool() throws Exception {
        String db = "durable_expiry_" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + db + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
            + "DB_CLOSE_DELAY=-1";
        RunState state;
        try (ConfigurableApplicationContext first = start(
            url,
            "--agentx.approval.ttl-ms=200",
            "--agentx.approval.expiry-check-interval-ms=60000")) {
            state = startSuspendedRun(first, "run_expiry_" + db);
            assertEquals(ToolApprovalStatus.PENDING, approval(first, state).status());
            assertEquals(ApprovalCheckpointStatus.WAITING_APPROVAL,
                checkpoint(first, state).status());
            assertEquals(0, UPSTREAM_WRITES.get());
        }

        try (ConfigurableApplicationContext second = start(
            url,
            "--agentx.approval.ttl-ms=200",
            "--agentx.approval.expiry-check-interval-ms=50")) {
            AgentRun failed = awaitTerminal(second, state.runId(), 15_000);
            assertEquals(RunStatus.FAILED, failed.status());
            assertTrue(failed.error() != null && failed.error().contains("expired"),
                failed.error());
            assertEquals(0, UPSTREAM_WRITES.get(),
                "an expired approval must never invoke the write tool");
            assertEquals(ToolApprovalStatus.EXPIRED, approval(second, state).status());
            assertEquals(ApprovalCheckpointStatus.COMPLETED,
                checkpoint(second, state).status());
        }
    }

    private ConfigurableApplicationContext start(String url) {
        return start(url, new String[0]);
    }

    private ConfigurableApplicationContext start(String url, String... extraArguments) {
        List<String> arguments = new ArrayList<>(List.of(
            "--server.port=0",
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.runtime=echo",
            "--agentx.worker.enabled=true",
            "--agentx.worker.poll-interval-ms=30",
            "--agentx.worker.lease-ttl-ms=1200",
            "--agentx.test.durable-runtime=true",
            "--agentx.approval.poll-interval-ms=20",
            "--agentx.approval.durable-resume=true",
            "--spring.datasource.url=" + url,
            "--spring.datasource.username=sa",
            "--spring.datasource.password="
        ));
        arguments.addAll(List.of(extraArguments));
        return new SpringApplicationBuilder(
            AgentxPlatformApplication.class, DurableRuntimeConfig.class).run(
            arguments.toArray(String[]::new));
    }

    private RunState startSuspendedRun(
        ConfigurableApplicationContext context,
        String id
    ) {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String token = tokens.issue(TENANT, WORKSPACE, "alice", AGENT, 120).value();
        Principal principal = tokens.verify(token);
        SessionService sessions = context.getBean(SessionService.class);
        String sessionId = sessions.create(principal, "durable approval", null).sessionId();
        RunService runs = context.getBean(RunService.class);
        AgentRun queued = runs.start(principal, sessionId, "create an order", "durable-" + id)
            .run();
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        ToolApprovalStore approvals = context.getBean(ToolApprovalStore.class);
        ApprovalCheckpointStore checkpoints = context.getBean(ApprovalCheckpointStore.class);
        while (System.nanoTime() < deadline) {
            List<ToolApproval> found = approvals.findByRun(queued.runId());
            if (!found.isEmpty()) {
                ToolApproval approval = found.get(0);
                if (checkpoints.findByApprovalId(approval.approvalId()).isPresent()) {
                    return new RunState(queued.runId(), approval.approvalId());
                }
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        throw new AssertionError("Run did not suspend at a durable approval checkpoint");
    }

    private AgentRun awaitTerminal(
        ConfigurableApplicationContext context,
        String runId,
        long timeoutMillis
    ) {
        RunStore runs = context.getBean(RunStore.class);
        long deadline = System.nanoTime() + Duration.ofMillis(timeoutMillis).toNanos();
        while (System.nanoTime() < deadline) {
            AgentRun run = runs.findById(runId).orElseThrow();
            if (run.status().isTerminal()) {
                return run;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        throw new AssertionError("Run did not complete after resume");
    }

    private static AgentRun run(ConfigurableApplicationContext context, String runId) {
        return context.getBean(RunStore.class).findById(runId).orElseThrow();
    }

    private static ToolApproval approval(
        ConfigurableApplicationContext context,
        RunState state
    ) {
        return context.getBean(ToolApprovalStore.class)
            .findById(state.approvalId())
            .orElseThrow();
    }

    private static ApprovalCheckpoint checkpoint(
        ConfigurableApplicationContext context,
        RunState state
    ) {
        return context.getBean(ApprovalCheckpointStore.class)
            .findByApprovalId(state.approvalId())
            .orElseThrow();
    }

    private record RunState(String runId, String approvalId) {
    }

    private static final class DurableTestRuntime implements AgentRuntime {

        private final ToolApprovalGate gate;
        private final ApprovalSuspensionService suspension;
        private final WriteExecutionLedger ledger;
        private final AtomicInteger upstreamWrites;
        private final AtomicBoolean timeoutMode;

        private DurableTestRuntime(
            ToolApprovalGate gate,
            ApprovalSuspensionService suspension,
            WriteExecutionLedger ledger,
            AtomicInteger upstreamWrites,
            AtomicBoolean timeoutMode
        ) {
            this.gate = gate;
            this.suspension = suspension;
            this.ledger = ledger;
            this.upstreamWrites = upstreamWrites;
            this.timeoutMode = timeoutMode;
        }

        @Override
        public Flux<RuntimeOutput> stream(RuntimeRequest request) {
            String callId = "call_" + request.runId();
            ToolInvocation invocation = invocation(request, callId, Map.of(
                "orderId", "secret-order-" + request.runId(), "amount", 42));
            ToolApproval pending = gate.submitApproval(invocation);
            suspension.suspend(request, pending);
            return Flux.just(
                new RuntimeOutput.ToolCallStarted(callId, TOOL),
                new RuntimeOutput.ApprovalSuspended(
                    pending.approvalId(), pending.toolCallId(), pending.toolName()));
        }

        @Override
        public Flux<RuntimeOutput> resumeApprovedWrite(
            RuntimeRequest request,
            ToolApproval approval
        ) {
            return Flux.defer(() -> {
                ToolInvocation invocation = invocation(
                    request, approval.toolCallId(), approval.arguments());
                var begun = ledger.begin(approval, invocation);
                List<RuntimeOutput> outputs = new ArrayList<>();
                if (begun.isEmpty()) {
                    outputs.add(new RuntimeOutput.ToolCallFailed(
                        approval.toolCallId(), approval.toolName()));
                    outputs.add(new RuntimeOutput.TextDelta(
                        "Approved write was already claimed; not executed again."));
                    return Flux.fromIterable(outputs);
                }
                upstreamWrites.incrementAndGet();
                if (timeoutMode.get()) {
                    ledger.finishUnknown(
                        begun.get().executionId(), ToolFailureKind.TIMEOUT, null);
                    outputs.add(new RuntimeOutput.ToolCallFailed(
                        approval.toolCallId(), approval.toolName()));
                    outputs.add(new RuntimeOutput.TextDelta(
                        "Upstream write may have succeeded but the receipt timed out."));
                } else {
                    ledger.finish(
                        begun.get().executionId(), ToolResult.success("order created"));
                    gate.complete(approval.approvalId(), true);
                    outputs.add(new RuntimeOutput.ToolCallCompleted(
                        approval.toolCallId(), approval.toolName()));
                    outputs.add(new RuntimeOutput.TextDelta(
                        "Approved write tool " + approval.toolName() + " completed (execution "
                            + begun.get().executionId() + ")."));
                }
                return Flux.fromIterable(outputs);
            });
        }

        private static ToolInvocation invocation(
            RuntimeRequest request,
            String callId,
            Map<String, Object> arguments
        ) {
            return new ToolInvocation(
                callId,
                TOOL,
                arguments,
                new ToolInvocationContext(
                    request.runId(), request.sessionId(), request.tenantId(),
                    request.workspaceId(), request.externalUserId(), request.agentId(),
                    request.roles()));
        }
    }
}
