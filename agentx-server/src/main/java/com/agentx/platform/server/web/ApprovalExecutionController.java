package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.execution.WriteExecutionPage;
import com.agentx.platform.core.execution.WriteExecutionQuery;
import com.agentx.platform.core.execution.WriteExecutionService;
import com.agentx.platform.protocol.ResolveWriteExecutionRequest;
import com.agentx.platform.protocol.WriteExecutionPageView;
import com.agentx.platform.protocol.WriteExecutionView;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Restricted execution-ledger inspection and human reconciliation. Access is
 * limited to scoped approver/auditor tokens; resolution is limited further to
 * approvers and never invokes a write tool. Unknown and out-of-scope
 * executions are indistinguishable.
 */
@RestController
@RequestMapping("/v1/approvals/executions")
public class ApprovalExecutionController {

    private final RequestAuthentication authentication;
    private final WriteExecutionService executions;

    public ApprovalExecutionController(
        RequestAuthentication authentication,
        WriteExecutionService executions
    ) {
        this.authentication = authentication;
        this.executions = executions;
    }

    @GetMapping
    public WriteExecutionPageView list(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestParam(name = "status", required = false) String status,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "runId", required = false) String runId,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        WriteExecutionPage page = executions.list(
            principal,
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

    @GetMapping("/{executionId}")
    public WriteExecutionView get(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String executionId
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        return ApiViews.writeExecution(executions.get(principal, executionId));
    }

    @PostMapping("/{executionId}/resolve")
    public WriteExecutionView resolve(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String executionId,
        @RequestBody(required = false) ResolveWriteExecutionRequest request
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        if (request == null) {
            throw PlatformException.invalid("outcome and note are required");
        }
        return ApiViews.writeExecution(
            executions.resolve(principal, executionId, request.outcome(), request.note()));
    }
}
