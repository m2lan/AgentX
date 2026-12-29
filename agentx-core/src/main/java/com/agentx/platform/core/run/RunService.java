package com.agentx.platform.core.run;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.agent.AgentCatalog;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.pricing.ModelCost;
import com.agentx.platform.core.pricing.ModelCostEstimator;
import com.agentx.platform.core.quota.QuotaScope;
import com.agentx.platform.core.quota.RunQuotaService;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.AgentRunConfiguration;
import com.agentx.platform.core.runtime.ConversationRole;
import com.agentx.platform.core.runtime.ConversationTurn;
import com.agentx.platform.core.runtime.ModelUsage;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Application boundary for starting, claiming, executing and cancelling runs.
 *
 * <p>Starting a run only commits it as queued. A worker claims it and invokes
 * the runtime. Only one worker can win a claim because the store's queued to
 * running transition is atomic.</p>
 */
public final class RunService {

    private static final Duration DEFAULT_RUNTIME_TIMEOUT = Duration.ofMinutes(5);
    private static final Duration DEFAULT_CANCEL_CHECK_INTERVAL = Duration.ofMillis(250);
    private static final int DEFAULT_RUN_PAGE_LIMIT = 50;
    private static final int MAX_RUN_PAGE_LIMIT = 200;
    private static final String TOOL_CALL_FAILED_ERROR = "Tool call failed";
    private static final String TOKEN_BUDGET_EXCEEDED_ERROR = "Run token budget exceeded";
    private static final String TOKEN_QUOTA_EXCEEDED_ERROR = "Run token quota exceeded";
    private static final String COST_QUOTA_EXCEEDED_ERROR = "Run cost quota exceeded";
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9._:-]{1,128}$");

    private final SessionService sessions;
    private final RunStore runs;
    private final AgentRuntime runtime;
    private final Clock clock;
    private final Duration runtimeTimeout;
    private final ConversationHistoryPolicy historyPolicy;
    private final long maxTotalTokens;
    private final Duration cancelCheckInterval;
    private final RunQuotaService quotas;
    private final ModelCostEstimator costEstimator;
    private final AgentCatalog agentCatalog;

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock
    ) {
        this(sessions, runs, runtime, clock, DEFAULT_RUNTIME_TIMEOUT,
            ConversationHistoryPolicy.defaults(), 0);
    }

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        ConversationHistoryPolicy historyPolicy
    ) {
        this(sessions, runs, runtime, clock, DEFAULT_RUNTIME_TIMEOUT, historyPolicy, 0);
    }

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        Duration runtimeTimeout
    ) {
        this(sessions, runs, runtime, clock, runtimeTimeout,
            ConversationHistoryPolicy.defaults(), 0);
    }

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        Duration runtimeTimeout,
        ConversationHistoryPolicy historyPolicy
    ) {
        this(sessions, runs, runtime, clock, runtimeTimeout, historyPolicy, 0);
    }

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        ConversationHistoryPolicy historyPolicy,
        long maxTotalTokens
    ) {
        this(sessions, runs, runtime, clock, DEFAULT_RUNTIME_TIMEOUT, historyPolicy, maxTotalTokens);
    }

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        Duration runtimeTimeout,
        ConversationHistoryPolicy historyPolicy,
        long maxTotalTokens
    ) {
        this(sessions, runs, runtime, clock, runtimeTimeout, historyPolicy, maxTotalTokens,
            DEFAULT_CANCEL_CHECK_INTERVAL);
    }

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        Duration runtimeTimeout,
        ConversationHistoryPolicy historyPolicy,
        long maxTotalTokens,
        Duration cancelCheckInterval
    ) {
        this(sessions, runs, runtime, clock, runtimeTimeout, historyPolicy, maxTotalTokens,
            cancelCheckInterval, null);
    }

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        Duration runtimeTimeout,
        ConversationHistoryPolicy historyPolicy,
        long maxTotalTokens,
        Duration cancelCheckInterval,
        RunQuotaService quotas
    ) {
        this(sessions, runs, runtime, clock, runtimeTimeout, historyPolicy, maxTotalTokens,
            cancelCheckInterval, quotas, null);
    }

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        Duration runtimeTimeout,
        ConversationHistoryPolicy historyPolicy,
        long maxTotalTokens,
        Duration cancelCheckInterval,
        RunQuotaService quotas,
        ModelCostEstimator costEstimator
    ) {
        this(sessions, runs, runtime, clock, runtimeTimeout, historyPolicy, maxTotalTokens,
            cancelCheckInterval, quotas, costEstimator, AgentCatalog.unmanaged());
    }

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        Duration runtimeTimeout,
        ConversationHistoryPolicy historyPolicy,
        long maxTotalTokens,
        Duration cancelCheckInterval,
        RunQuotaService quotas,
        ModelCostEstimator costEstimator,
        AgentCatalog agentCatalog
    ) {
        this.sessions = sessions;
        this.runs = runs;
        this.runtime = runtime;
        this.clock = clock;
        this.runtimeTimeout = runtimeTimeout;
        this.historyPolicy = Objects.requireNonNull(historyPolicy, "historyPolicy");
        if (maxTotalTokens < 0) {
            throw new IllegalArgumentException("maxTotalTokens must not be negative");
        }
        if (cancelCheckInterval == null || cancelCheckInterval.isZero()
            || cancelCheckInterval.isNegative()) {
            throw new IllegalArgumentException("cancelCheckInterval must be positive");
        }
        this.maxTotalTokens = maxTotalTokens;
        this.cancelCheckInterval = cancelCheckInterval;
        this.quotas = quotas;
        this.costEstimator = costEstimator;
        this.agentCatalog = agentCatalog == null ? AgentCatalog.unmanaged() : agentCatalog;
    }

    public RunStartResult start(
        Principal principal,
        String sessionId,
        String message,
        String idempotencyKey
    ) {
        validateMessage(message);
        String normalizedKey = normalizeIdempotencyKey(idempotencyKey);
        AgentSession session = sessions.requireOwned(principal, sessionId);
        if (normalizedKey != null) {
            Optional<AgentRun> existing = runs.findByIdempotencyKey(sessionId, normalizedKey);
            if (existing.isPresent()) {
                AgentRun run = existing.get();
                if (!run.input().equals(message)) {
                    throw new PlatformException(
                        PlatformException.Code.CONFLICT,
                        "Idempotency-Key was already used with a different message"
                    );
                }
                return new RunStartResult(run, false);
            }
        }
        Long agentVersion = null;
        if (agentCatalog != null) {
            AgentRunConfiguration configuration = agentCatalog.resolveForStart(
                session.tenantId(), session.workspaceId(), session.agentId()).orElse(null);
            if (configuration != null) {
                agentVersion = configuration.version();
            }
        }
        if (quotas != null) {
            quotas.checkRunStart(principal);
        }
        Instant now = clock.instant();
        AgentRun queued = new AgentRun(
            "run_" + UUID.randomUUID().toString().replace("-", ""),
            session.sessionId(),
            session.tenantId(),
            session.workspaceId(),
            session.externalUserId(),
            session.agentId(),
            message,
            RunStatus.QUEUED,
            null,
            null,
            now,
            null,
            principal.roles(),
            agentVersion
        );
        RunCreation creation = runs.create(queued, normalizedKey);
        AgentRun run = creation.run();
        if (!creation.created() && !run.input().equals(message)) {
            throw new PlatformException(
                PlatformException.Code.CONFLICT,
                "Idempotency-Key was already used with a different message"
            );
        }
        return new RunStartResult(run, creation.created());
    }

    public List<String> queuedRunIds(int limit) {
        if (limit < 1) {
            return List.of();
        }
        return runs.findQueuedRunIds(Math.min(limit, 100));
    }

    public AgentRun claimForExecution(String runId, String workerId, Instant leaseExpiresAt) {
        return runs.markRunning(runId, workerId, clock.instant(), leaseExpiresAt);
    }

    public boolean renewLease(String runId, String workerId, Instant leaseExpiresAt) {
        return runs.renewLease(runId, workerId, clock.instant(), leaseExpiresAt);
    }

    public int failExpiredRuns(Instant now, int limit) {
        return runs.failExpiredRuns(now, limit);
    }

    public AgentRun executeClaimed(AgentRun running, String workerId) {
        if (running.status() != RunStatus.RUNNING) {
            throw PlatformException.invalid("Only a running run can be executed");
        }
        AgentRun persisted = current(running);
        if (persisted.status() != RunStatus.RUNNING) {
            return persisted;
        }
        AgentSession session = sessions.requireExisting(running.sessionId());
        AgentRunConfiguration agentConfig = null;
        if (persisted.agentVersion() != null) {
            try {
                agentConfig = agentCatalog.findVersion(
                    persisted.tenantId(),
                    persisted.workspaceId(),
                    persisted.agentId(),
                    persisted.agentVersion()
                ).orElse(null);
            } catch (RuntimeException unavailable) {
                agentConfig = null;
            }
            if (agentConfig == null) {
                return failIfStillRunning(
                    running, workerId, null, "Agent configuration is not available");
            }
        }
        RuntimeRequest request = new RuntimeRequest(
            running.runId(),
            session.sessionId(),
            session.tenantId(),
            session.workspaceId(),
            session.externalUserId(),
            session.agentId(),
            running.input(),
            session.context(),
            conversationHistory(running),
            persisted.roles(),
            agentConfig
        );
        StringBuilder reply = new StringBuilder();
        AtomicLong usedTokens = new AtomicLong();
        AtomicReference<String> suspendedApproval = new AtomicReference<>();
        try {
            runtime.stream(request)
                .takeUntilOther(cancelSignal(running.runId()))
                .timeout(runtimeTimeout)
                .doOnNext(output -> {
                    if (output instanceof RuntimeOutput.TextDelta delta
                        && delta.text() != null
                        && !delta.text().isEmpty()) {
                        appendWithLease(running, workerId, () -> runs.appendMessageDelta(
                            running.runId(), workerId, delta.text(), clock.instant()));
                        reply.append(delta.text());
                    } else if (output instanceof RuntimeOutput.ToolCallStarted started) {
                        appendToolEvent(running, workerId, RunEventTypes.TOOL_CALL_STARTED,
                            started.toolCallId(), started.toolName(), null);
                    } else if (output instanceof RuntimeOutput.ToolCallCompleted completed) {
                        appendToolEvent(running, workerId, RunEventTypes.TOOL_CALL_COMPLETED,
                            completed.toolCallId(), completed.toolName(), null);
                    } else if (output instanceof RuntimeOutput.ToolCallFailed failed) {
                        appendToolEvent(running, workerId, RunEventTypes.TOOL_CALL_FAILED,
                            failed.toolCallId(), failed.toolName(), TOOL_CALL_FAILED_ERROR);
                    } else if (output instanceof RuntimeOutput.ApprovalSuspended suspended) {
                        suspendedApproval.set(suspended.approvalId());
                    } else if (output instanceof RuntimeOutput.RetrievalCompleted retrieval) {
                        appendWithLease(running, workerId, () ->
                            runs.appendRetrievalCompleted(
                                running.runId(), workerId, retrieval.toolCallId(),
                                retrieval.citations(), clock.instant()));
                    } else if (output instanceof ModelUsage usage) {
                        appendWithLease(running, workerId, () -> runs.appendModelUsage(
                            running.runId(), workerId, usage, clock.instant()));
                        Optional<ModelCost> cost = costEstimator == null
                            ? Optional.empty()
                            : costEstimator.estimate(usage);
                        if (cost.isPresent()) {
                            ModelCost estimated = cost.get();
                            appendWithLease(running, workerId, () -> runs.appendModelCost(
                                running.runId(), workerId, estimated, clock.instant()));
                        }
                        boolean exceededTokens = quotas != null
                            && quotas.recordTokens(QuotaScope.of(running), usage.totalTokens());
                        boolean exceededCost = quotas != null && cost.isPresent()
                            && quotas.recordCost(QuotaScope.of(running), cost.get().totalCost());
                        if (exceededTokens) {
                            throw new TokenQuotaExceededSignal();
                        }
                        if (exceededCost) {
                            throw new CostQuotaExceededSignal();
                        }
                        if (maxTotalTokens > 0
                            && usedTokens.addAndGet(usage.totalTokens()) > maxTotalTokens) {
                            throw new TokenBudgetExceededSignal();
                        }
                    }
                })
                .blockLast();
        } catch (RunCancelledSignal ignored) {
            return current(running);
        } catch (TokenBudgetExceededSignal ignored) {
            return failIfStillRunning(
                running, workerId, reply.toString(), TOKEN_BUDGET_EXCEEDED_ERROR);
        } catch (TokenQuotaExceededSignal ignored) {
            return failIfStillRunning(
                running, workerId, reply.toString(), TOKEN_QUOTA_EXCEEDED_ERROR);
        } catch (CostQuotaExceededSignal ignored) {
            return failIfStillRunning(
                running, workerId, reply.toString(), COST_QUOTA_EXCEEDED_ERROR);
        } catch (PersistenceFailure failure) {
            throw failure.cause;
        } catch (RuntimeException runtimeFailure) {
            if (suspendedApproval.get() != null) {
                runs.releaseLeaseForSuspension(running.runId(), workerId, clock.instant());
                return current(running);
            }
            return failIfStillRunning(running, workerId, reply.toString(), "Agent runtime failed");
        }

        if (suspendedApproval.get() != null) {
            runs.releaseLeaseForSuspension(running.runId(), workerId, clock.instant());
            return current(running);
        }
        if (current(running).status() != RunStatus.RUNNING) {
            return current(running);
        }
        if (reply.isEmpty()) {
            return failIfStillRunning(running, workerId, null, "Agent runtime produced no reply");
        }
        try {
            return runs.succeed(running.runId(), workerId, reply.toString(), clock.instant());
        } catch (PlatformException e) {
            if (e.code() == PlatformException.Code.CONFLICT) {
                AgentRun current = current(running);
                if (current.status().isTerminal()) {
                    return current;
                }
            }
            throw e;
        }
    }

    public AgentRun requireOwned(Principal principal, String runId) {
        if (runId == null || runId.isBlank()) {
            throw PlatformException.notFound("Run not found");
        }
        AgentRun run = runs.findById(runId)
            .orElseThrow(() -> PlatformException.notFound("Run not found"));
        boolean owned = run.tenantId().equals(principal.tenantId())
            && run.workspaceId().equals(principal.workspaceId())
            && run.externalUserId().equals(principal.externalUserId())
            && run.agentId().equals(principal.agentId());
        if (!owned) {
            throw PlatformException.notFound("Run not found");
        }
        return run;
    }

    /**
     * Lists one owned session's runs newest first with an opaque keyset cursor.
     * Ownership comes only from the authenticated principal and session check.
     */
    public RunPage listRuns(
        Principal principal,
        String sessionId,
        Integer requestedLimit,
        String cursor
    ) {
        return listRuns(principal, sessionId, requestedLimit, cursor, null);
    }

    /**
     * Lists one owned session's runs newest first, optionally narrowed by an
     * exact status before keyset pagination so page sizes and cursors remain
     * stable within the filtered sequence.
     */
    public RunPage listRuns(
        Principal principal,
        String sessionId,
        Integer requestedLimit,
        String cursor,
        String requestedStatus
    ) {
        return listRuns(principal, sessionId, requestedLimit, cursor, requestedStatus, null);
    }

    /**
     * Lists one owned session's runs newest first, optionally narrowed by
     * status and a strict createdAt lower bound before keyset pagination.
     */
    public RunPage listRuns(
        Principal principal,
        String sessionId,
        Integer requestedLimit,
        String cursor,
        String requestedStatus,
        Instant createdAfter
    ) {
        return listRuns(
            principal, sessionId, requestedLimit, cursor, requestedStatus,
            createdAfter, null);
    }

    /**
     * Lists one owned session's runs newest first, optionally narrowed by
     * status and strict createdAt lower/upper bounds before keyset pagination.
     */
    public RunPage listRuns(
        Principal principal,
        String sessionId,
        Integer requestedLimit,
        String cursor,
        String requestedStatus,
        Instant createdAfter,
        Instant createdBefore
    ) {
        sessions.requireOwned(principal, sessionId);
        int limit = requestedLimit == null ? DEFAULT_RUN_PAGE_LIMIT : requestedLimit;
        if (limit < 1 || limit > MAX_RUN_PAGE_LIMIT) {
            throw PlatformException.invalid(
                "limit must be between 1 and " + MAX_RUN_PAGE_LIMIT);
        }
        RunCursor after = cursor == null ? null : RunCursor.decode(cursor);
        RunStatus status = null;
        if (requestedStatus != null) {
            try {
                status = RunStatus.valueOf(
                    requestedStatus.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException exception) {
                throw PlatformException.invalid(
                    "status must be one of queued, running, succeeded, failed, cancelled");
            }
        }
        List<AgentRun> found = runs.listBySession(
            sessionId,
            after == null ? null : after.createdAt(),
            after == null ? null : after.runId(),
            limit + 1,
            status,
            createdAfter,
            createdBefore
        );
        boolean hasMore = found.size() > limit;
        List<AgentRun> page = hasMore ? found.subList(0, limit) : found;
        String nextCursor = hasMore ? RunCursor.encode(page.get(page.size() - 1)) : null;
        return new RunPage(page, nextCursor);
    }

    /**
     * Lists runs owned by the caller across sessions, newest first, optionally
     * narrowed by exact status and strict createdAt bounds before keyset
     * pagination.
     */
    public RunPage listOwnedRuns(
        Principal principal,
        Integer requestedLimit,
        String cursor,
        String requestedStatus
    ) {
        return listOwnedRuns(
            principal, requestedLimit, cursor, requestedStatus, null, null);
    }

    /**
     * Same cross-session owned read with an optional strict lower createdAt
     * bound before keyset pagination.
     */
    public RunPage listOwnedRuns(
        Principal principal,
        Integer requestedLimit,
        String cursor,
        String requestedStatus,
        Instant createdAfter
    ) {
        return listOwnedRuns(
            principal, requestedLimit, cursor, requestedStatus, createdAfter, null);
    }

    /**
     * Same cross-session owned read with optional strict createdAt bounds and
     * keyset pagination. The scope comes only from the authenticated principal.
     */
    public RunPage listOwnedRuns(
        Principal principal,
        Integer requestedLimit,
        String cursor,
        String requestedStatus,
        Instant createdAfter,
        Instant createdBefore
    ) {
        int limit = requestedLimit == null ? DEFAULT_RUN_PAGE_LIMIT : requestedLimit;
        if (limit < 1 || limit > MAX_RUN_PAGE_LIMIT) {
            throw PlatformException.invalid(
                "limit must be between 1 and " + MAX_RUN_PAGE_LIMIT);
        }
        RunCursor after = cursor == null ? null : RunCursor.decode(cursor);
        RunStatus status = null;
        if (requestedStatus != null) {
            try {
                status = RunStatus.valueOf(
                    requestedStatus.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException exception) {
                throw PlatformException.invalid(
                    "status must be one of queued, running, succeeded, failed, cancelled");
            }
        }
        List<AgentRun> found = runs.listOwned(
            principal.tenantId(),
            principal.workspaceId(),
            principal.externalUserId(),
            principal.agentId(),
            after == null ? null : after.createdAt(),
            after == null ? null : after.runId(),
            limit + 1,
            status,
            createdAfter,
            createdBefore
        );
        boolean hasMore = found.size() > limit;
        List<AgentRun> page = hasMore ? found.subList(0, limit) : found;
        String nextCursor = hasMore ? RunCursor.encode(page.get(page.size() - 1)) : null;
        return new RunPage(page, nextCursor);
    }

    public List<RunEvent> events(Principal principal, String runId) {
        requireOwned(principal, runId);
        return runs.events(runId);
    }

    /**
     * Reconstructs ordered, already-public citations from the run event journal.
     * Only locating metadata and bounded excerpts were persisted.
     */
    public List<RetrievalCitation> citations(String runId) {
        List<RetrievalCitation> citations = new ArrayList<>();
        for (RunEvent event : runs.events(runId)) {
            if (!RunEventTypes.RETRIEVAL_COMPLETED.equals(event.type())
                || event.data() == null) {
                continue;
            }
            Object value = event.data().get("citations");
            if (!(value instanceof List<?> items)) {
                continue;
            }
            for (Object item : items) {
                if (!(item instanceof Map<?, ?> map)) {
                    continue;
                }
                RetrievalCitation citation = citation(map);
                if (citation != null) {
                    citations.add(citation);
                }
            }
        }
        return List.copyOf(citations);
    }

    private static RetrievalCitation citation(Map<?, ?> map) {
        Object score = map.get("score");
        if (!(score instanceof Number number)) {
            return null;
        }
        try {
            return new RetrievalCitation(
                text(map.get("kbId")),
                text(map.get("documentId")),
                text(map.get("documentName")),
                text(map.get("chunkId")),
                map.get("parentChunkId") == null ? null : text(map.get("parentChunkId")),
                text(map.get("headingPath")),
                text(map.get("locator")),
                number.doubleValue(),
                text(map.get("excerpt")));
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    public List<RunEvent> eventsAfter(Principal principal, String runId, long afterSequence) {
        return eventsAfter(principal, runId, afterSequence, null, null);
    }

    /**
     * Returns events after a sequence, optionally narrowed to one exact event
     * type after the same ownership check.
     */
    public List<RunEvent> eventsAfter(
        Principal principal,
        String runId,
        long afterSequence,
        String requestedType
    ) {
        return eventsAfter(principal, runId, afterSequence, requestedType, null);
    }

    /**
     * Returns events after a sequence, optionally narrowed by exact type and
     * capped to an optional page size after filtering.
     */
    public List<RunEvent> eventsAfter(
        Principal principal,
        String runId,
        long afterSequence,
        String requestedType,
        Integer requestedLimit
    ) {
        return eventsAfterPage(
            principal, runId, afterSequence, requestedType, requestedLimit).items();
    }

    /**
     * Same filtered read as {@link #eventsAfter(Principal, String, long, String, Integer)},
     * additionally returning the last returned sequence when a requested page
     * size was exceeded so the caller can continue with {@code after}.
     */
    public RunEventPage eventsAfterPage(
        Principal principal,
        String runId,
        long afterSequence,
        String requestedType,
        Integer requestedLimit
    ) {
        requireOwned(principal, runId);
        String type = null;
        if (requestedType != null) {
            type = requestedType.strip();
            if (type.isEmpty() || type.length() > 64) {
                throw PlatformException.invalid(
                    "type filter must be between 1 and 64 characters");
            }
        }
        if (requestedLimit != null && (requestedLimit < 1 || requestedLimit > 500)) {
            throw PlatformException.invalid("limit must be between 1 and 500");
        }
        List<RunEvent> events = runs.eventsAfter(runId, afterSequence);
        List<RunEvent> filtered = events;
        if (type != null) {
            String filter = type;
            filtered = events.stream().filter(event -> filter.equals(event.type())).toList();
        }
        if (requestedLimit != null && filtered.size() > requestedLimit) {
            List<RunEvent> page = filtered.subList(0, requestedLimit);
            return new RunEventPage(page, page.get(page.size() - 1).sequence());
        }
        return new RunEventPage(filtered, null);
    }

    public AgentRun cancel(Principal principal, String runId) {
        requireOwned(principal, runId);
        return runs.cancel(runId, clock.instant());
    }

    private AgentRun failIfStillRunning(
        AgentRun running,
        String workerId,
        String partialReply,
        String error
    ) {
        AgentRun current = current(running);
        if (current.status() == RunStatus.CANCELLED || current.status().isTerminal()) {
            return current;
        }
        try {
            return runs.fail(running.runId(), workerId, partialReply, error, clock.instant());
        } catch (PlatformException e) {
            if (e.code() == PlatformException.Code.CONFLICT) {
                AgentRun afterConflict = current(running);
                if (afterConflict.status().isTerminal()) {
                    return afterConflict;
                }
            }
            throw e;
        }
    }

    private AgentRun current(AgentRun fallback) {
        return runs.findById(fallback.runId()).orElse(fallback);
    }

    private List<ConversationTurn> conversationHistory(AgentRun running) {
        if (historyPolicy.maxRuns() == 0 || historyPolicy.maxChars() == 0) {
            return List.of();
        }
        List<AgentRun> recent = runs.recentSucceededRuns(
            running.sessionId(), running.runId(), running.createdAt(), historyPolicy.maxRuns());
        List<AgentRun> selectedNewestFirst = new ArrayList<>();
        int usedChars = 0;
        for (AgentRun previous : recent) {
            if (previous.reply() == null) {
                continue;
            }
            int cost = previous.input().length() + previous.reply().length();
            if (cost > historyPolicy.maxChars() - usedChars) {
                break;
            }
            selectedNewestFirst.add(previous);
            usedChars += cost;
        }
        Collections.reverse(selectedNewestFirst);
        List<ConversationTurn> turns = new ArrayList<>(selectedNewestFirst.size() * 2);
        for (AgentRun previous : selectedNewestFirst) {
            turns.add(new ConversationTurn(ConversationRole.USER, previous.input()));
            turns.add(new ConversationTurn(ConversationRole.ASSISTANT, previous.reply()));
        }
        return List.copyOf(turns);
    }

    private void appendWithLease(AgentRun running, String workerId, Runnable write) {
        try {
            write.run();
        } catch (PlatformException e) {
            if (e.code() == PlatformException.Code.CONFLICT && isCancelled(running.runId())) {
                throw new RunCancelledSignal();
            }
            throw new PersistenceFailure(e);
        } catch (RuntimeException e) {
            throw new PersistenceFailure(e);
        }
    }

    private void appendToolEvent(
        AgentRun running,
        String workerId,
        String eventType,
        String toolCallId,
        String toolName,
        String error
    ) {
        appendWithLease(running, workerId, () -> runs.appendToolEvent(
            running.runId(),
            workerId,
            eventType,
            normalizeToolEventField(toolCallId, "unknown-call"),
            normalizeToolEventField(toolName, "unknown-tool"),
            error,
            clock.instant()
        ));
    }

    private static String normalizeToolEventField(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.length() <= 128 ? value : value.substring(0, 128);
    }

    private boolean isCancelled(String runId) {
        return runs.findById(runId)
            .map(run -> run.status() == RunStatus.CANCELLED)
            .orElse(false);
    }

    /**
     * Emits once when the persisted run leaves RUNNING (cancelled, failed by
     * lease expiry, or terminated). Cancelling the downstream Flux via
     * takeUntilOther disposes the runtime subscription and its model stream.
     */
    private Flux<Long> cancelSignal(String runId) {
        return Flux.interval(cancelCheckInterval, cancelCheckInterval)
            .publishOn(Schedulers.boundedElastic())
            .filter(tick -> !isRunRunning(runId))
            .take(1)
            .doOnNext(tick -> safeInterrupt(runId));
    }

    private boolean isRunRunning(String runId) {
        try {
            return runs.findById(runId).map(run -> run.status() == RunStatus.RUNNING).orElse(false);
        } catch (RuntimeException failure) {
            return true;
        }
    }

    private void safeInterrupt(String runId) {
        try {
            runtime.interrupt(runId);
        } catch (RuntimeException ignored) {
            // Interrupt is best-effort; cancelling the Flux already disposes the subscription.
        }
    }

    private static void validateMessage(String message) {
        if (message == null || message.isBlank()) {
            throw PlatformException.invalid("message must not be blank");
        }
        if (message.length() > 20_000) {
            throw PlatformException.invalid("message must be at most 20000 characters");
        }
    }

    private static String normalizeIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null) {
            return null;
        }
        if (!IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw PlatformException.invalid(
                "Idempotency-Key must contain 1-128 characters from [A-Za-z0-9._:-]");
        }
        return idempotencyKey;
    }

    private static final class RunCancelledSignal extends RuntimeException {
    }

    private static final class TokenBudgetExceededSignal extends RuntimeException {
    }

    private static final class TokenQuotaExceededSignal extends RuntimeException {
    }

    private static final class CostQuotaExceededSignal extends RuntimeException {
    }

    private static final class PersistenceFailure extends RuntimeException {

        private final RuntimeException cause;

        private PersistenceFailure(RuntimeException cause) {
            this.cause = cause;
        }
    }
}
