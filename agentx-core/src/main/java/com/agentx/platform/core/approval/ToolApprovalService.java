package com.agentx.platform.core.approval;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.tool.ToolInvocation;
import com.agentx.platform.core.tool.ToolInvocationContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Coordinates durable write-tool approvals inside a run.
 *
 * <p>This first version blocks the calling tool-invocation thread while it
 * polls the approval row. A worker can release its execution slot through
 * {@link ToolApprovalWaitListener} while a human decides, but the waiting
 * thread itself remains blocked. The approval wait is bounded by its own TTL
 * and by the run's runtime timeout.</p>
 *
 * <p>An optional {@link ToolApprovalWaitListener} can observe the start and
 * end of the blocking wait so a worker can release that slot. The listener
 * cannot change the decision and does not make the wait durable.</p>
 */
public final class ToolApprovalService implements ToolApprovalGate {

    public static final int DEFAULT_PENDING_LIMIT = 50;
    public static final int MAX_PENDING_LIMIT = 200;
    public static final int MAX_BATCH_DECISIONS = 50;

    private static final int MAX_PENDING_FILTER_LENGTH = 128;
    private static final int MAX_CURSOR_LENGTH = 512;
    private static final int MAX_BATCH_ID_LENGTH = 160;
    private static final int MAX_REASON_LENGTH = 500;

    private final RunStore runs;
    private final ToolApprovalStore approvals;
    private final Clock clock;
    private final Duration ttl;
    private final Duration pollInterval;
    private final ApprovalAccessPolicy accessPolicy;
    private final ToolApprovalWaitListener waitListener;
    private final int requiredApprovals;

    public ToolApprovalService(
        RunStore runs,
        ToolApprovalStore approvals,
        Clock clock,
        Duration ttl,
        Duration pollInterval
    ) {
        this(runs, approvals, clock, ttl, pollInterval, new ApprovalAccessPolicy(false));
    }

    public ToolApprovalService(
        RunStore runs,
        ToolApprovalStore approvals,
        Clock clock,
        Duration ttl,
        Duration pollInterval,
        ApprovalAccessPolicy accessPolicy
    ) {
        this(runs, approvals, clock, ttl, pollInterval, accessPolicy,
            ToolApprovalWaitListener.none());
    }

    public ToolApprovalService(
        RunStore runs,
        ToolApprovalStore approvals,
        Clock clock,
        Duration ttl,
        Duration pollInterval,
        ApprovalAccessPolicy accessPolicy,
        ToolApprovalWaitListener waitListener
    ) {
        this(runs, approvals, clock, ttl, pollInterval, accessPolicy, waitListener, 1);
    }

    public ToolApprovalService(
        RunStore runs,
        ToolApprovalStore approvals,
        Clock clock,
        Duration ttl,
        Duration pollInterval,
        ApprovalAccessPolicy accessPolicy,
        ToolApprovalWaitListener waitListener,
        int requiredApprovals
    ) {
        this.runs = Objects.requireNonNull(runs, "runs");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("Approval TTL must be positive");
        }
        if (pollInterval == null || pollInterval.isZero() || pollInterval.isNegative()) {
            throw new IllegalArgumentException("Approval poll interval must be positive");
        }
        this.ttl = ttl;
        this.pollInterval = pollInterval;
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
        this.waitListener = Objects.requireNonNull(waitListener, "waitListener");
        if (requiredApprovals < 1 || requiredApprovals > 10) {
            throw new IllegalArgumentException("requiredApprovals must be between 1 and 10");
        }
        if (requiredApprovals > 1 && !approvals.supportsApprovalQuorum()) {
            throw new IllegalArgumentException(
                "Approval store does not support requiredApprovals greater than 1");
        }
        this.requiredApprovals = requiredApprovals;
    }

    public int requiredApprovals() {
        return requiredApprovals;
    }

    public int approvalCount(String approvalId) {
        return approvals.approvalCount(approvalId);
    }

    @Override
    public ToolApproval submitApproval(ToolInvocation invocation) {
        ToolInvocationContext context = Objects.requireNonNull(
            invocation.context(), "tool invocation context");
        Instant now = clock.instant();
        String approvalId = "apr_" + UUID.randomUUID().toString().replace("-", "");
        ToolApproval pending = new ToolApproval(
            approvalId,
            context.runId(),
            invocation.callId() == null || invocation.callId().isBlank()
                ? "unknown-call" : invocation.callId(),
            invocation.toolName(),
            invocation.arguments(),
            ToolApprovalStatus.PENDING,
            now,
            null,
            null,
            null,
            null
        );
        approvals.createPending(pending, now);
        return pending;
    }

    @Override
    public boolean supportsDurableApproval() {
        return true;
    }

    @Override
    public ToolApproval requestApproval(ToolInvocation invocation) {
        ToolInvocationContext context = Objects.requireNonNull(
            invocation.context(), "tool invocation context");
        ToolApproval pending = submitApproval(invocation);
        String approvalId = pending.approvalId();
        Instant now = pending.createdAt();
        Instant deadline = now.plus(ttl);
        boolean waitObserved = false;
        try {
            try {
                waitListener.approvalWaitStarted(context.runId());
                waitObserved = true;
            } catch (RuntimeException ignored) {
                // Advisory slot accounting must never change approval semantics.
            }
            while (true) {
                if (Thread.currentThread().isInterrupted()) {
                    return approvals.cancel(approvalId, clock.instant());
                }
                ToolApproval current = approvals.findById(approvalId)
                    .orElseThrow(() -> PlatformException.notFound("Approval not found"));
                if (current.status() != ToolApprovalStatus.PENDING) {
                    return current;
                }
                Instant checkTime = clock.instant();
                AgentRun run = runs.findById(context.runId()).orElse(null);
                if (run == null || run.status() != RunStatus.RUNNING) {
                    return approvals.cancel(approvalId, checkTime);
                }
                if (!checkTime.isBefore(deadline)) {
                    return approvals.expire(approvalId, checkTime);
                }
                try {
                    Thread.sleep(Math.max(1, pollInterval.toMillis()));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return approvals.cancel(approvalId, clock.instant());
                }
            }
        } finally {
            if (waitObserved) {
                try {
                    waitListener.approvalWaitEnded(context.runId());
                } catch (RuntimeException ignored) {
                    // See the start callback: slot accounting is advisory.
                }
            }
        }
    }

    @Override
    public void complete(String approvalId, boolean success) {
        approvals.complete(approvalId, success, clock.instant());
    }

    /**
     * Lists approvals for a run after normalizing PENDING rows to CANCELLED
     * when the run is no longer RUNNING.
     */
    public List<ToolApproval> list(String runId) {
        return list(runId, null);
    }

    /**
     * Lists approvals for a run, optionally narrowed by an exact status after
     * the existing pending-cancellation normalization for non-running runs.
     */
    public List<ToolApproval> list(String runId, String requestedStatus) {
        return list(runId, requestedStatus, null);
    }

    /**
     * Lists approvals for a run, optionally narrowed by exact status and tool
     * name after the existing pending-cancellation normalization.
     */
    public List<ToolApproval> list(
        String runId,
        String requestedStatus,
        String requestedToolName
    ) {
        return list(runId, requestedStatus, requestedToolName, null);
    }

    /**
     * Lists approvals for a run, optionally narrowed by exact status/tool name
     * and capped after filtering. The existing storage order is preserved.
     */
    public List<ToolApproval> list(
        String runId,
        String requestedStatus,
        String requestedToolName,
        Integer requestedLimit
    ) {
        return listPage(runId, requestedStatus, requestedToolName, requestedLimit, null).items();
    }

    /**
     * Lists a run's approvals after pending-cancellation normalization and
     * optional status/tool filters, optionally starting strictly after an
     * opaque (createdAt, approvalId) keyset cursor and capped to a page size.
     */
    public ToolApprovalPage listPage(
        String runId,
        String requestedStatus,
        String requestedToolName,
        Integer requestedLimit,
        String cursor
    ) {
        ToolApprovalStatus status = null;
        if (requestedStatus != null) {
            try {
                status = ToolApprovalStatus.valueOf(
                    requestedStatus.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException exception) {
                throw PlatformException.invalid(
                    "status must be one of pending, approved, rejected, cancelled, expired, executed, failed");
            }
        }
        String toolName = null;
        if (requestedToolName != null) {
            toolName = requestedToolName.strip();
            if (toolName.isEmpty() || toolName.length() > 128) {
                throw PlatformException.invalid(
                    "toolName filter must be between 1 and 128 characters");
            }
        }
        if (requestedLimit != null && (requestedLimit < 1 || requestedLimit > 200)) {
            throw PlatformException.invalid("limit must be between 1 and 200");
        }
        PendingApprovalCursor after = cursor == null ? null : decodePendingCursor(cursor);
        AgentRun run = runs.findById(runId)
            .orElseThrow(() -> PlatformException.notFound("Run not found"));
        normalizePendingForNonRunning(run);
        List<ToolApproval> found = approvals.findByRun(runId);
        ToolApprovalStatus filter = status;
        String toolFilter = toolName;
        List<ToolApproval> filtered = found.stream()
            .filter(approval -> filter == null || approval.status() == filter)
            .filter(approval -> toolFilter == null || toolFilter.equals(approval.toolName()))
            .filter(approval -> after == null
                || approval.createdAt().isAfter(after.createdAt())
                || (approval.createdAt().equals(after.createdAt())
                    && approval.approvalId().compareTo(after.approvalId()) > 0))
            .toList();
        if (requestedLimit != null && filtered.size() > requestedLimit) {
            List<ToolApproval> page = filtered.subList(0, requestedLimit);
            ToolApproval last = page.get(page.size() - 1);
            return new ToolApprovalPage(
                page, new PendingApprovalCursor(last.createdAt(), last.approvalId()).encode());
        }
        return new ToolApprovalPage(filtered, null);
    }

    /**
     * Lists approvals only when the authenticated caller is the run owner or a
     * scoped {@code approver}. Unknown and out-of-scope runs look the same.
     */
    public List<ToolApproval> list(Principal actor, String runId) {
        return list(actor, runId, null);
    }

    /**
     * Lists viewable run approvals, optionally narrowed by status after the
     * same owner/approver and run-scope authorization as the unfiltered view.
     */
    public List<ToolApproval> list(Principal actor, String runId, String requestedStatus) {
        return list(actor, runId, requestedStatus, null);
    }

    /**
     * Lists viewable run approvals, optionally narrowed by status and exact
     * tool name after the same owner/approver and run-scope authorization.
     */
    public List<ToolApproval> list(
        Principal actor,
        String runId,
        String requestedStatus,
        String requestedToolName
    ) {
        return list(actor, runId, requestedStatus, requestedToolName, null);
    }

    /**
     * Lists viewable run approvals with the same authorization, narrowed by
     * exact status/tool name and optionally capped after filtering.
     */
    public List<ToolApproval> list(
        Principal actor,
        String runId,
        String requestedStatus,
        String requestedToolName,
        Integer requestedLimit
    ) {
        requireViewableRun(actor, runId);
        return list(runId, requestedStatus, requestedToolName, requestedLimit);
    }

    /**
     * Returns one approval only when the caller can view its run and the
     * approval actually belongs to that run.
     */
    public ToolApproval get(Principal actor, String runId, String approvalId) {
        AgentRun run = requireViewableRun(actor, runId);
        normalizePendingForNonRunning(run);
        return approvals.findById(approvalId)
            .filter(found -> found.runId().equals(runId))
            .orElseThrow(() -> PlatformException.notFound("Approval not found"));
    }

    /**
     * Same viewable-run authorization and filtering as {@link #list(Principal,String,String,String,Integer)},
     * with a keyset cursor and optional next cursor returned.
     */
    public ToolApprovalPage listPage(
        Principal actor,
        String runId,
        String requestedStatus,
        String requestedToolName,
        Integer requestedLimit,
        String cursor
    ) {
        requireViewableRun(actor, runId);
        return listPage(runId, requestedStatus, requestedToolName, requestedLimit, cursor);
    }

    /**
     * Decides an approval with caller authorization. Under independent approval,
     * the owner can still view the request but receives {@code 403 forbidden}
     * when trying to decide; a different same-scope approver is required.
     */
    public ToolApproval decide(
        Principal actor,
        String runId,
        String approvalId,
        boolean approve
    ) {
        return decide(actor, runId, approvalId, approve, null);
    }

    public ToolApproval decide(
        Principal actor,
        String runId,
        String approvalId,
        boolean approve,
        String reason
    ) {
        AgentRun run = requireViewableRun(actor, runId);
        approvals.findById(approvalId)
            .filter(found -> found.runId().equals(runId))
            .orElseThrow(() -> PlatformException.notFound("Approval not found"));
        if (!accessPolicy.mayDecide(actor, run)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN,
                "An independent approver is required to decide this approval");
        }
        return decide(runId, approvalId, approve, actor.externalUserId(), reason);
    }

    /**
     * Applies a bounded batch of decisions through the same authorization,
     * scope and conditional-transition rules as {@link #decide(Principal,
     * String, String, boolean)}. Structural errors in the request reject the
     * whole batch before anything is decided; per-item authorization, missing
     * resource and state conflicts are returned in the result list. Items are
     * independent and are not rolled back when a later item fails.
     */
    public List<ApprovalBatchResult> decideBatch(
        Principal actor,
        List<ApprovalDecision> decisions
    ) {
        Objects.requireNonNull(actor, "actor");
        if (decisions == null || decisions.isEmpty()
            || decisions.size() > MAX_BATCH_DECISIONS) {
            throw PlatformException.invalid(
                "decisions must contain between 1 and " + MAX_BATCH_DECISIONS + " items");
        }
        Set<String> approvalIds = new HashSet<>();
        for (int index = 0; index < decisions.size(); index++) {
            ApprovalDecision decision = decisions.get(index);
            if (decision == null) {
                throw PlatformException.invalid("decisions[" + index + "] must not be null");
            }
            requireBatchId("runId", decision.runId());
            requireBatchId("approvalId", decision.approvalId());
            normalizeReason(decision.reason());
            if (!approvalIds.add(decision.approvalId())) {
                throw PlatformException.invalid("Duplicate approvalId in batch");
            }
        }
        List<ApprovalBatchResult> results = new ArrayList<>(decisions.size());
        for (int index = 0; index < decisions.size(); index++) {
            ApprovalDecision decision = decisions.get(index);
            try {
                ToolApproval approval = decide(
                    actor, decision.runId(), decision.approvalId(), decision.approve(),
                    decision.reason());
                results.add(new ApprovalBatchResult(index, approval, null, null));
            } catch (PlatformException failure) {
                results.add(new ApprovalBatchResult(
                    index,
                    null,
                    failure.code().name().toLowerCase(Locale.ROOT),
                    failure.getMessage()));
            }
        }
        return List.copyOf(results);
    }

    private static void requireBatchId(String field, String value) {
        if (value == null || value.isBlank() || value.length() > MAX_BATCH_ID_LENGTH) {
            throw PlatformException.invalid(
                field + " must be between 1 and " + MAX_BATCH_ID_LENGTH + " characters");
        }
    }

    /**
     * Lists the recorded quorum votes for one approval. Visibility is the same
     * as the approval list: the run owner or a scoped approver. A missing or
     * mismatched approval is reported as not found without leaking its run.
     */
    public List<ApprovalVote> votes(Principal actor, String runId, String approvalId) {
        return votes(actor, runId, approvalId, null);
    }

    /**
     * Returns vote history in its existing order, optionally capped after the
     * same run/approval visibility checks.
     */
    public List<ApprovalVote> votes(
        Principal actor,
        String runId,
        String approvalId,
        Integer requestedLimit
    ) {
        return votesPage(actor, runId, approvalId, requestedLimit, null).items();
    }

    /**
     * Returns vote history in (decidedAt, approverExternalUserId) order,
     * optionally starting strictly after an opaque keyset cursor and capped to
     * a page size after the same run/approval visibility checks.
     */
    public ApprovalVotePage votesPage(
        Principal actor,
        String runId,
        String approvalId,
        Integer requestedLimit,
        String cursor
    ) {
        requireViewableRun(actor, runId);
        approvals.findById(approvalId)
            .filter(found -> found.runId().equals(runId))
            .orElseThrow(() -> PlatformException.notFound("Approval not found"));
        if (requestedLimit != null && (requestedLimit < 1 || requestedLimit > 200)) {
            throw PlatformException.invalid("limit must be between 1 and 200");
        }
        ApprovalVoteCursor after = cursor == null ? null : decodeVoteCursor(cursor);
        List<ApprovalVote> filtered = approvals.votes(approvalId).stream()
            .filter(vote -> after == null
                || vote.decidedAt().isAfter(after.decidedAt())
                || (vote.decidedAt().equals(after.decidedAt())
                    && vote.approverExternalUserId()
                        .compareTo(after.approverExternalUserId()) > 0))
            .toList();
        if (requestedLimit != null && filtered.size() > requestedLimit) {
            List<ApprovalVote> page = filtered.subList(0, requestedLimit);
            ApprovalVote last = page.get(page.size() - 1);
            return new ApprovalVotePage(
                page, new ApprovalVoteCursor(
                    last.decidedAt(), last.approverExternalUserId()).encode());
        }
        return new ApprovalVotePage(filtered, null);
    }

    /**
     * Cross-run review queue for a principal with the {@code approver} role. It
     * is scoped by the principal's tenant/workspace/agent and excludes that
     * principal's own runs, so a four-eyes approver never sees their own
     * request as review work.
     */
    public List<ToolApproval> pendingForApprover(Principal actor, Integer requestedLimit) {
        return pendingForApprover(actor, PendingApprovalQuery.firstPage(requestedLimit)).items();
    }

    /**
     * Returns one page of the scoped approver queue after applying optional
     * narrowing filters and a keyset cursor, still restricted to other users'
     * PENDING approvals on RUNNING runs.
     */
    public PendingApprovalPage pendingForApprover(
        Principal actor,
        PendingApprovalQuery query
    ) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(query, "query");
        if (!accessPolicy.hasApproverRole(actor)) {
            throw new PlatformException(
                PlatformException.Code.FORBIDDEN, "The approver role is required");
        }
        int limit = query.limit() == null ? DEFAULT_PENDING_LIMIT : query.limit();
        if (limit < 1 || limit > MAX_PENDING_LIMIT) {
            throw PlatformException.invalid(
                "limit must be between 1 and " + MAX_PENDING_LIMIT);
        }
        requirePendingFilterBounded("toolName", query.toolName());
        requirePendingFilterBounded("externalUserId", query.externalUserId());
        PendingApprovalCursor after = query.cursor() == null
            ? null
            : decodePendingCursor(query.cursor());
        List<ToolApproval> rows = approvals.findPendingForApprover(
            actor.tenantId(),
            actor.workspaceId(),
            actor.agentId(),
            actor.externalUserId(),
            query.toolName(),
            query.externalUserId(),
            after,
            limit + 1
        );
        if (rows.size() <= limit) {
            return new PendingApprovalPage(rows, null);
        }
        List<ToolApproval> items = List.copyOf(rows.subList(0, limit));
        ToolApproval last = items.get(items.size() - 1);
        String nextCursor = new PendingApprovalCursor(
            last.createdAt(), last.approvalId()).encode();
        return new PendingApprovalPage(items, nextCursor);
    }

    private static PendingApprovalCursor decodePendingCursor(String cursor) {
        if (cursor.length() > MAX_CURSOR_LENGTH) {
            throw PlatformException.invalid("cursor is invalid");
        }
        try {
            return PendingApprovalCursor.decode(cursor);
        } catch (IllegalArgumentException exception) {
            throw PlatformException.invalid("cursor is invalid");
        }
    }

    private static ApprovalVoteCursor decodeVoteCursor(String cursor) {
        if (cursor.length() > MAX_CURSOR_LENGTH) {
            throw PlatformException.invalid("cursor is invalid");
        }
        try {
            return ApprovalVoteCursor.decode(cursor);
        } catch (IllegalArgumentException exception) {
            throw PlatformException.invalid("cursor is invalid");
        }
    }

    private static void requirePendingFilterBounded(String name, String value) {
        if (value != null && (value.isBlank() || value.length() > MAX_PENDING_FILTER_LENGTH)) {
            throw PlatformException.invalid(
                name + " must be between 1 and " + MAX_PENDING_FILTER_LENGTH + " characters");
        }
    }

    private AgentRun requireViewableRun(Principal actor, String runId) {
        Objects.requireNonNull(actor, "actor");
        if (runId == null || runId.isBlank()) {
            throw PlatformException.notFound("Run not found");
        }
        AgentRun run = runs.findById(runId)
            .orElseThrow(() -> PlatformException.notFound("Run not found"));
        if (!accessPolicy.mayView(actor, run)) {
            throw PlatformException.notFound("Run not found");
        }
        return run;
    }

    private void normalizePendingForNonRunning(AgentRun run) {
        if (run.status() == RunStatus.RUNNING) {
            return;
        }
        Instant now = clock.instant();
        for (ToolApproval approval : approvals.findByRun(run.runId())) {
            if (approval.status() == ToolApprovalStatus.PENDING) {
                approvals.cancel(approval.approvalId(), now);
            }
        }
    }

    /**
     * Approves or rejects a pending approval. Repeated identical decisions are
     * idempotent; opposite or late decisions are conflicts.
     */
    public ToolApproval decide(
        String runId,
        String approvalId,
        boolean approve,
        String decidedBy
    ) {
        return decide(runId, approvalId, approve, decidedBy, null);
    }

    public ToolApproval decide(
        String runId,
        String approvalId,
        boolean approve,
        String decidedBy,
        String reason
    ) {
        ToolApproval approval = approvals.findById(approvalId)
            .filter(found -> found.runId().equals(runId))
            .orElseThrow(() -> PlatformException.notFound("Approval not found"));
        AgentRun run = runs.findById(runId)
            .orElseThrow(() -> PlatformException.notFound("Run not found"));
        Instant now = clock.instant();
        if (run.status() != RunStatus.RUNNING) {
            approvals.cancel(approvalId, now);
            throw conflict("Run is no longer running; approval cannot be decided");
        }
        if (approve && approvals.supportsApprovalQuorum()) {
            ToolApprovalStore.QuorumApproval result =
                approvals.approveWithQuorum(
                    approvalId, decidedBy, requiredApprovals, now, normalizeReason(reason));
            ToolApproval updated = result.approval();
            if (!result.runActive()) {
                approvals.cancel(approvalId, now);
                throw conflict("Run is no longer running; approval cannot be decided");
            }
            if (updated.status() == ToolApprovalStatus.APPROVED
                || updated.status() == ToolApprovalStatus.PENDING) {
                return updated;
            }
            throw conflict("Approval is already " + updated.status().name().toLowerCase());
        }
        ToolApprovalStatus target = approve
            ? ToolApprovalStatus.APPROVED
            : ToolApprovalStatus.REJECTED;
        ToolApproval updated = approvals.decideWithReason(
            approvalId, target, decidedBy, now, normalizeReason(reason));
        if (updated.status() == target) {
            return updated;
        }
        if (updated.status() == ToolApprovalStatus.PENDING) {
            // The database saw the run no longer RUNNING/live after the service check.
            approvals.cancel(approvalId, now);
            throw conflict("Run is no longer running; approval cannot be decided");
        }
        throw conflict("Approval is already " + updated.status().name().toLowerCase());
    }

    /**
     * Redacts arguments of terminal approval records older than {@code cutoff}.
     */
    public int redactTerminalArgumentsBefore(Instant cutoff) {
        Objects.requireNonNull(cutoff, "cutoff");
        return approvals.redactTerminalArgumentsBefore(cutoff);
    }

    private static String normalizeReason(String reason) {
        if (reason == null) {
            return null;
        }
        String normalized = reason.strip();
        if (normalized.isEmpty()) {
            return null;
        }
        if (normalized.length() > MAX_REASON_LENGTH) {
            throw PlatformException.invalid(
                "reason must be at most " + MAX_REASON_LENGTH + " characters");
        }
        return normalized;
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
