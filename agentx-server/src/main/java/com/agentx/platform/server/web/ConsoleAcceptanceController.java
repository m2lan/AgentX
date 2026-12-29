package com.agentx.platform.server.web;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalStatus;
import com.agentx.platform.core.approval.ToolApprovalStore;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.execution.WriteExecutionStatus;
import com.agentx.platform.core.execution.WriteExecutionStore;
import com.agentx.platform.core.tool.ToolFailureKind;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.SeedApprovalRequest;
import com.agentx.platform.protocol.SeedApprovalView;
import com.agentx.platform.protocol.SeedExecutionRequest;
import com.agentx.platform.protocol.SeedExecutionView;
import com.agentx.platform.server.console.ConsoleSessionService;
import com.agentx.platform.server.console.ConsoleSessionService.AdminSession;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Local acceptance-only helper for the console approval browser flow. It is
 * absent unless agentx.console.acceptance.enabled=true, requires an
 * authenticated console administrator with CSRF, and only seeds a real PENDING
 * approval for a RUNNING run. It never invokes a write tool and never appears
 * in production defaults.
 */
@RestController
@RequestMapping("/console/api/acceptance")
@ConditionalOnProperty(
    prefix = "agentx.console", name = "acceptance.enabled", havingValue = "true")
public class ConsoleAcceptanceController {

    private final ConsoleSessionService sessions;
    private final SessionService sessionService;
    private final RunService runService;
    private final ToolApprovalStore approvals;
    private final WriteExecutionStore executions;
    private final Clock clock;

    public ConsoleAcceptanceController(
        ConsoleSessionService sessions,
        SessionService sessionService,
        RunService runService,
        ToolApprovalStore approvals,
        WriteExecutionStore executions,
        Clock clock
    ) {
        this.sessions = sessions;
        this.sessionService = sessionService;
        this.runService = runService;
        this.approvals = approvals;
        this.executions = executions;
        this.clock = clock;
    }

    @PostMapping("/approvals")
    public SeedApprovalView seedApproval(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody SeedApprovalRequest request,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAgentWrite(httpRequest, csrf, true);
        if (request == null || request.agentId() == null || request.agentId().isBlank()) {
            throw com.agentx.platform.core.error.PlatformException.invalid("agentId is required");
        }
        String agentId = request.agentId().trim();
        Instant now = clock.instant();
        Principal owner = new Principal(
            session.tenantId(),
            session.workspaceId(),
            "console-acceptance-owner",
            agentId,
            "embed",
            now.plusSeconds(600),
            Set.of());
        String sessionId = sessionService.create(owner, "acceptance approval seed", null).sessionId();
        AgentRun queued = runService.start(
            owner, sessionId, "synthetic approval seed", null).run();
        AgentRun running = runService.claimForExecution(
            queued.runId(), "console-acceptance-seed", now.plusSeconds(120));
        String approvalId = "apr_" + UUID.randomUUID().toString().replace("-", "");
        String toolName = "synthetic_write_note";
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("note", "synthetic console approval acceptance");
        ToolApproval pending = new ToolApproval(
            approvalId,
            running.runId(),
            "call_" + approvalId.substring(4),
            toolName,
            arguments,
            ToolApprovalStatus.PENDING,
            now,
            null,
            null,
            null,
            null);
        approvals.createPending(pending, now);
        return new SeedApprovalView(running.runId(), approvalId, toolName);
    }

    /**
     * Seeds one scoped UNKNOWN_OUTCOME execution for the browser reconciliation
     * flow. It never invokes a write tool.
     */
    @PostMapping("/executions")
    public SeedExecutionView seedExecution(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody SeedExecutionRequest request,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAgentWrite(httpRequest, csrf, true);
        if (request == null || request.agentId() == null || request.agentId().isBlank()) {
            throw com.agentx.platform.core.error.PlatformException.invalid("agentId is required");
        }
        String agentId = request.agentId().trim();
        Instant now = clock.instant();
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String executionId = "wxe_acceptance_" + suffix;
        String approvalId = "apr_acceptance_" + suffix;
        WriteExecutionRecord pending = WriteExecutionRecord.pending(
            executionId, approvalId, "run_acceptance_" + suffix, "call_" + suffix,
            "synthetic_write_note", session.tenantId(), session.workspaceId(), agentId,
            "console-acceptance-owner", now);
        if (!executions.begin(pending, now)) {
            throw new IllegalStateException("Could not seed acceptance execution");
        }
        WriteExecutionRecord finished = executions.finish(
            executionId, WriteExecutionStatus.UNKNOWN_OUTCOME, null,
            ToolFailureKind.TIMEOUT, now);
        return new SeedExecutionView(
            finished.executionId(), finished.toolName(), "unknown_outcome",
            finished.failureClass().name().toLowerCase());
    }
}
