package com.agentx.platform.server.web;

import com.agentx.platform.core.approval.ApprovalBatchResult;
import com.agentx.platform.core.approval.ApprovalDecision;
import com.agentx.platform.core.approval.ApprovalVotePage;
import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.approval.ToolApprovalPage;
import com.agentx.platform.core.approval.ToolApprovalService;
import com.agentx.platform.core.approval.PendingApprovalPage;
import com.agentx.platform.core.approval.PendingApprovalQuery;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.ApprovalBatchDecision;
import com.agentx.platform.protocol.ApprovalBatchRequest;
import com.agentx.platform.protocol.ApprovalBatchResponse;
import com.agentx.platform.protocol.ApprovalBatchResultView;
import com.agentx.platform.protocol.ApprovalDecisionReasonRequest;
import com.agentx.platform.protocol.ApprovalVoteView;
import com.agentx.platform.protocol.ErrorView;
import com.agentx.platform.protocol.ToolApprovalView;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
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
    public static final String NEXT_VOTE_CURSOR_HEADER =
        "X-AgentX-Approval-Vote-Next-Cursor";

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
    public ResponseEntity<List<ToolApprovalView>> list(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId,
        @RequestParam(name = "status", required = false) String status,
        @RequestParam(name = "toolName", required = false) String toolName,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        ToolApprovalPage page = approvals.listPage(
            principal, runId, status, toolName, limit, cursor);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (page.nextCursor() != null) {
            response.header(NEXT_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(page.items().stream().map(this::view).toList());
    }

    @GetMapping("/runs/{runId}/approvals/{approvalId}")
    public ToolApprovalView get(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId,
        @PathVariable String approvalId
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        return view(approvals.get(principal, runId, approvalId));
    }

    @GetMapping("/runs/{runId}/approvals/{approvalId}/votes")
    public ResponseEntity<List<ApprovalVoteView>> votes(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId,
        @PathVariable String approvalId,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        ApprovalVotePage page = approvals.votesPage(
            principal, runId, approvalId, limit, cursor);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (page.nextCursor() != null) {
            response.header(NEXT_VOTE_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(page.items().stream()
            .map(vote -> new ApprovalVoteView(
                vote.approverExternalUserId(), vote.decidedAt(), vote.reason()))
            .toList());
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
            .map(this::view)
            .toList());
    }

    @PostMapping("/runs/{runId}/approvals/{approvalId}/approve")
    public ToolApprovalView approve(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId,
        @PathVariable String approvalId,
        @RequestBody(required = false) ApprovalDecisionReasonRequest request
    ) {
        return decide(authorization, runId, approvalId, true,
            request == null ? null : request.reason());
    }

    @PostMapping("/runs/{runId}/approvals/{approvalId}/reject")
    public ToolApprovalView reject(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId,
        @PathVariable String approvalId,
        @RequestBody(required = false) ApprovalDecisionReasonRequest request
    ) {
        return decide(authorization, runId, approvalId, false,
            request == null ? null : request.reason());
    }

    /**
     * Applies a bounded batch of approve/reject decisions with the same
     * authorization and conditional-transition rules as a single decision.
     * The HTTP status is 200 for a structurally valid batch; each item reports
     * its own success or safe error and earlier items are not rolled back.
     */
    @PostMapping("/approvals/batch-decide")
    public ApprovalBatchResponse batchDecide(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestBody ApprovalBatchRequest request
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        if (request == null || request.decisions() == null) {
            throw PlatformException.invalid("decisions must contain between 1 and "
                + ToolApprovalService.MAX_BATCH_DECISIONS + " items");
        }
        if (request.decisions().isEmpty()
            || request.decisions().size() > ToolApprovalService.MAX_BATCH_DECISIONS) {
            throw PlatformException.invalid("decisions must contain between 1 and "
                + ToolApprovalService.MAX_BATCH_DECISIONS + " items");
        }
        List<ApprovalDecision> decisions = new ArrayList<>(request.decisions().size());
        for (int index = 0; index < request.decisions().size(); index++) {
            ApprovalBatchDecision item = request.decisions().get(index);
            if (item == null) {
                throw PlatformException.invalid("decisions[" + index + "] must not be null");
            }
            boolean approve;
            if ("approve".equals(item.decision())) {
                approve = true;
            } else if ("reject".equals(item.decision())) {
                approve = false;
            } else {
                throw PlatformException.invalid("decision must be approve or reject");
            }
            decisions.add(new ApprovalDecision(
                item.runId(), item.approvalId(), approve, item.reason()));
        }
        List<ApprovalBatchResult> results = approvals.decideBatch(principal, decisions);
        return new ApprovalBatchResponse(results.stream()
            .map(result -> new ApprovalBatchResultView(
                result.index(),
                result.ok(),
                result.approval() == null ? null : view(result.approval()),
                result.errorCode() == null
                    ? null
                    : new ErrorView(result.errorCode(), result.errorMessage())))
            .toList());
    }

    private ToolApprovalView decide(
        String authorization,
        String runId,
        String approvalId,
        boolean approve,
        String reason
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        ToolApproval approval = approvals.decide(
            principal, runId, approvalId, approve, reason);
        return view(approval);
    }

    private ToolApprovalView view(ToolApproval approval) {
        return ApiViews.approval(
            approval,
            approvals.approvalCount(approval.approvalId()),
            approvals.requiredApprovals());
    }
}
