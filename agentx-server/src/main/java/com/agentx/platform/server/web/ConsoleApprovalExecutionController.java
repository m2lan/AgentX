package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.console.AdminAuditActions;
import com.agentx.platform.core.console.AdminAuditService;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.execution.WriteExecutionPage;
import com.agentx.platform.core.execution.WriteExecutionQuery;
import com.agentx.platform.core.execution.WriteExecutionService;
import com.agentx.platform.protocol.ResolveWriteExecutionRequest;
import com.agentx.platform.protocol.WriteExecutionPageView;
import com.agentx.platform.protocol.WriteExecutionView;
import com.agentx.platform.server.console.ConsoleSessionService;
import com.agentx.platform.server.console.ConsoleSessionService.ApproverSession;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

/**
 * Same-origin console wrapper for execution-ledger reconciliation. It uses only
 * the independent approver session/cookie, never the administrator session or
 * admin key. Every state-changing request requires the session CSRF token.
 */
@RestController
@RequestMapping("/console/api/approvals/executions")
public class ConsoleApprovalExecutionController {

    private final ConsoleSessionService sessions;
    private final WriteExecutionService executions;
    private final AdminAuditService audit;

    public ConsoleApprovalExecutionController(
        ConsoleSessionService sessions,
        WriteExecutionService executions,
        AdminAuditService audit
    ) {
        this.sessions = sessions;
        this.executions = executions;
        this.audit = audit;
    }

    @GetMapping
    public WriteExecutionPageView list(
        @RequestParam(name = "status", required = false) String status,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "runId", required = false) String runId,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor,
        HttpServletRequest httpRequest
    ) {
        ApproverSession session = sessions.requireApprover(httpRequest, null, false);
        WriteExecutionPage page = executions.list(
            principal(session),
            new WriteExecutionQuery(
                WriteExecutionService.parseStatus(status),
                toolName,
                runId,
                cursor,
                limit));
        return new WriteExecutionPageView(
            page.items().stream().map(ApiViews::writeExecution).toList(),
            page.nextCursor());
    }

    @PostMapping("/{executionId}/resolve")
    public WriteExecutionView resolve(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @PathVariable String executionId,
        @RequestBody(required = false) ResolveWriteExecutionRequest request,
        HttpServletRequest httpRequest
    ) {
        ApproverSession session = sessions.requireApprover(httpRequest, csrf, true);
        if (request == null) {
            throw PlatformException.invalid("outcome and note are required");
        }
        var resolved = executions.resolve(
            principal(session), executionId, request.outcome(), request.note());
        audit.record(
            session.username(), session.tenantId(), session.workspaceId(),
            Set.of(WriteExecutionService.APPROVER_ROLE),
            AdminAuditActions.EXECUTION_RESOLVE, "write_execution",
            executionId, "success");
        return ApiViews.writeExecution(resolved);
    }

    private static Principal principal(ApproverSession session) {
        return new Principal(
            session.tenantId(),
            session.workspaceId(),
            session.externalUserId(),
            session.agentId(),
            "console",
            session.expiresAt(),
            Set.of(WriteExecutionService.APPROVER_ROLE));
    }
}
