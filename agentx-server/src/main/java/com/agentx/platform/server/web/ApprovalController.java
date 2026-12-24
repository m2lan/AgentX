package com.agentx.platform.server.web;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.protocol.ToolApprovalView;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Human confirmation endpoints for write-tool requests. The same authenticated
 * run owner is allowed to decide in this baseline; independent approver roles
 * are not implemented yet.
 */
@RestController
@RequestMapping("/v1")
public class ApprovalController {

    private final RequestAuthentication authentication;
    private final RunService runs;
    private final ToolApprovalService approvals;

    public ApprovalController(
        RequestAuthentication authentication,
        RunService runs,
        ToolApprovalService approvals
    ) {
        this.authentication = authentication;
        this.runs = runs;
        this.approvals = approvals;
    }

    @GetMapping("/runs/{runId}/approvals")
    public List<ToolApprovalView> list(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        runs.requireOwned(principal, runId);
        return approvals.list(runId).stream().map(ApiViews::approval).toList();
    }

    @PostMapping("/runs/{runId}/approvals/{approvalId}/approve")
    public ToolApprovalView approve(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId,
        @PathVariable String approvalId
    ) {
        return decide(authorization, runId, approvalId, true);
    }

    @PostMapping("/runs/{runId}/approvals/{approvalId}/reject")
    public ToolApprovalView reject(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId,
        @PathVariable String approvalId
    ) {
        return decide(authorization, runId, approvalId, false);
    }

    private ToolApprovalView decide(
        String authorization,
        String runId,
        String approvalId,
        boolean approve
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        runs.requireOwned(principal, runId);
        ToolApproval approval = approvals.decide(
            runId, approvalId, approve, principal.externalUserId());
        return ApiViews.approval(approval);
    }
}
