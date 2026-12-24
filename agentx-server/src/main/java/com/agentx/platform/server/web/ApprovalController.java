package com.agentx.platform.server.web;

import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalService;
import com.agentx.platform.core.approval.PendingApprovalPage;
import com.agentx.platform.core.approval.PendingApprovalQuery;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.protocol.ToolApprovalView;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Human confirmation endpoints for write-tool requests. Authorization is
 * enforced inside {@link ToolApprovalService}: the run owner can inspect
 * approvals, and a same-scope principal with the {@code approver} role can
 * inspect and decide them. The optional independent-approver mode forbids the
 * run owner from deciding.
 */
@RestController
@RequestMapping("/v1")
public class ApprovalController {

    public static final String NEXT_CURSOR_HEADER = "X-AgentX-Approval-Next-Cursor";

    private final RequestAuthentication authentication;
    private final ToolApprovalService approvals;

    public ApprovalController(
        RequestAuthentication authentication,
        ToolApprovalService approvals
    ) {
        this.authentication = authentication;
        this.approvals = approvals;
    }

    @GetMapping("/runs/{runId}/approvals")
    public List<ToolApprovalView> list(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        return approvals.list(principal, runId).stream().map(ApiViews::approval).toList();
    }

    /**
     * Cross-run review queue for approvers. It only includes other users'
     * PENDING approvals in RUNNING runs within the approver's own
     * tenant/workspace/agent scope.
     */
    @GetMapping("/approvals/pending")
    public ResponseEntity<List<ToolApprovalView>> pending(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "externalUserId", required = false) String externalUserId,
        @RequestParam(name = "cursor", required = false) String cursor
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        PendingApprovalPage page = approvals.pendingForApprover(
            principal,
            new PendingApprovalQuery(toolName, externalUserId, cursor, limit));
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (page.nextCursor() != null) {
            response.header(NEXT_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(page.items()
            .stream()
            .map(ApiViews::approval)
            .toList());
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
        ToolApproval approval = approvals.decide(
            principal, runId, approvalId, approve);
        return ApiViews.approval(approval);
    }
}
