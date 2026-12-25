package com.agentx.platform.server;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalService;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that waiting for a write-tool approval releases the run's execution
 * slot so another run can start, while the waiting run remains RUNNING.
 */
class ApprovalWaitReleasesWorkerSlotTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "worker", "slot", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "worker", "slot", "test", "admin", "key", "0123456789", "abcdef");
    private static ConfigurableApplicationContext context;

    @BeforeAll
    static void startPlatform() {
        context = new SpringApplicationBuilder(
            TestRuntimeConfiguration.class, AgentxPlatformApplication.class)
            .web(WebApplicationType.NONE)
            .run(
                "--agentx.security.signing-secret=" + SIGNING_SECRET,
                "--agentx.security.admin-key=" + ADMIN_KEY,
                "--agentx.runtime=approval-wait-test",
                "--agentx.worker.concurrency=1",
                "--agentx.worker.max-active-runs=2",
                "--agentx.worker.poll-interval-ms=20",
                "--agentx.worker.lease-ttl-ms=3000",
                "--agentx.approval.poll-interval-ms=20",
                "--agentx.approval.ttl-ms=20000",
                "--agentx.run.cancel-check-interval-ms=50",
                "--spring.datasource.url=jdbc:h2:mem:approval_worker_slot;MODE=PostgreSQL;"
                    + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "--spring.datasource.username=sa",
                "--spring.datasource.password="
            );
    }

    @AfterAll
    static void stopPlatform() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void waitingApprovalReleasesTheOnlyExecutionSlotAndResumesAfterApproval() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        Principal alice = tokens.verify(tokens.issue(
            "tenant-slot", "workspace-1", "alice", "agent-1", 60).value());
        SessionService sessions = context.getBean(SessionService.class);
        RunService runs = context.getBean(RunService.class);
        ToolApprovalService approvals = context.getBean(ToolApprovalService.class);
        String sessionId = sessions.create(alice, "slot test", null).sessionId();

        AgentRun waiting = runs.start(alice, sessionId, "needs-approval", "slot-wait").run();
        ToolApproval pending = awaitPending(approvals, waiting.runId());

        AgentRun quick = runs.start(alice, sessionId, "quick", "slot-quick").run();
        AgentRun quickResult = awaitTerminal(
            runs, alice, quick.runId(), 5_000);
        assertEquals(RunStatus.SUCCEEDED, quickResult.status(), quickResult.reply());
        assertEquals("quick:quick", quickResult.reply());
        assertEquals(RunStatus.RUNNING, runs.requireOwned(alice, waiting.runId()).status(),
            "the waiting run must stay RUNNING while another run uses the released slot");

        ToolApproval decided = approvals.decide(
            alice, waiting.runId(), pending.approvalId(), true);
        assertEquals(ToolApprovalStatus.APPROVED, decided.status());
        AgentRun waitingResult = awaitTerminal(runs, alice, waiting.runId(), 5_000);
        assertEquals(RunStatus.SUCCEEDED, waitingResult.status(), waitingResult.reply());
        assertEquals("approved-reply", waitingResult.reply());

        // The resumed run must return its permit too; a later run must still start.
        AgentRun after = runs.start(alice, sessionId, "quick", "slot-after").run();
        assertEquals(RunStatus.SUCCEEDED,
            awaitTerminal(runs, alice, after.runId(), 5_000).status());
    }

    private static ToolApproval awaitPending(ToolApprovalService approvals, String runId)
        throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            List<ToolApproval> approvalsForRun = approvals.list(runId);
            if (!approvalsForRun.isEmpty()
                && approvalsForRun.get(0).status() == ToolApprovalStatus.PENDING) {
                return approvalsForRun.get(0);
            }
            Thread.sleep(20);
        }
        throw new AssertionError("approval did not become PENDING for run " + runId);
    }

    private static AgentRun awaitTerminal(
        RunService runs, Principal owner, String runId, long timeoutMillis
    ) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        AgentRun run = runs.requireOwned(owner, runId);
        while (!run.status().isTerminal() && System.nanoTime() < deadline) {
            Thread.sleep(20);
            run = runs.requireOwned(owner, runId);
        }
        assertNotNull(run);
        assertTrue(run.status().isTerminal(),
            "run " + runId + " did not finish; status=" + run.status());
        return run;
    }

    /**
     * Passed explicitly as a source (not annotated with @Configuration) so
     * other tests' component scans never discover this test-only runtime.
     */
    static class TestRuntimeConfiguration {

        @Bean
        AgentRuntime approvalWaitingRuntime(ToolApprovalService approvals) {
            return new AgentRuntime() {
                @Override
                public Flux<RuntimeOutput> stream(RuntimeRequest request) {
                    if (!"needs-approval".equals(request.input())) {
                        return Flux.just(new RuntimeOutput.TextDelta("quick:" + request.input()));
                    }
                    return Flux.defer(() -> {
                        ToolInvocation invocation = new ToolInvocation(
                            "call_wait_1",
                            "write_test",
                            Map.of("value", 1),
                            new ToolInvocationContext(
                                request.runId(),
                                request.sessionId(),
                                request.tenantId(),
                                request.workspaceId(),
                                request.externalUserId(),
                                request.agentId()
                            )
                        );
                        ToolApproval approval = approvals.requestApproval(invocation);
                        if (approval != null && approval.status() == ToolApprovalStatus.APPROVED) {
                            approvals.complete(approval.approvalId(), true);
                            return Flux.just(new RuntimeOutput.TextDelta("approved-reply"));
                        }
                        return Flux.just(new RuntimeOutput.TextDelta("not-approved"));
                    });
                }
            };
        }
    }
}
