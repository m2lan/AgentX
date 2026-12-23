package com.agentx.platform.core.run;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunEventTypes;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * First vertical slice: validates ownership, invokes a runtime, records every
 * public event and returns a terminal run snapshot.
 *
 * <p>This service blocks until the runtime finishes. It is intentionally the
 * synchronous v0 path; the asynchronous event API will be added behind the
 * same run store and event contract rather than changing the wire event names.</p>
 */
public final class RunService {

    private static final Duration DEFAULT_RUNTIME_TIMEOUT = Duration.ofSeconds(120);

    private final SessionService sessions;
    private final RunRepository runs;
    private final RunEventStore events;
    private final AgentRuntime runtime;
    private final Clock clock;
    private final Duration runtimeTimeout;

    public RunService(
        SessionService sessions,
        RunRepository runs,
        RunEventStore events,
        AgentRuntime runtime,
        Clock clock
    ) {
        this(sessions, runs, events, runtime, clock, DEFAULT_RUNTIME_TIMEOUT);
    }

    public RunService(
        SessionService sessions,
        RunRepository runs,
        RunEventStore events,
        AgentRuntime runtime,
        Clock clock,
        Duration runtimeTimeout
    ) {
        this.sessions = sessions;
        this.runs = runs;
        this.events = events;
        this.runtime = runtime;
        this.clock = clock;
        this.runtimeTimeout = runtimeTimeout;
    }

    public AgentRun execute(Principal principal, String sessionId, String message) {
        if (message == null || message.isBlank()) {
            throw PlatformException.invalid("message must not be blank");
        }
        if (message.length() > 20_000) {
            throw PlatformException.invalid("message must be at most 20000 characters");
        }
        AgentSession session = sessions.requireOwned(principal, sessionId);
        Instant startedAt = clock.instant();
        AgentRun run = new AgentRun(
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
            startedAt,
            null
        );
        runs.save(run);
        events.append(run.runId(), RunEventTypes.RUN_QUEUED, null, null);

        AgentRun running = run.withStatus(RunStatus.RUNNING, null, null, null);
        runs.save(running);
        events.append(running.runId(), RunEventTypes.RUN_STARTED, null, null);

        RuntimeRequest request = new RuntimeRequest(
            running.runId(),
            session.sessionId(),
            session.tenantId(),
            session.workspaceId(),
            session.externalUserId(),
            session.agentId(),
            message,
            session.context()
        );
        StringBuilder reply = new StringBuilder();
        try {
            runtime.stream(request)
                .timeout(runtimeTimeout)
                .doOnNext(output -> {
                    if (output instanceof RuntimeOutput.TextDelta delta
                        && delta.text() != null
                        && !delta.text().isEmpty()) {
                        reply.append(delta.text());
                        events.append(running.runId(), RunEventTypes.MESSAGE_DELTA, delta.text(), null);
                    }
                })
                .blockLast();

            if (reply.isEmpty()) {
                throw new IllegalStateException("Agent runtime completed without producing a reply");
            }
            AgentRun completed = running.withStatus(
                RunStatus.SUCCEEDED,
                reply.toString(),
                null,
                clock.instant()
            );
            runs.save(completed);
            events.append(completed.runId(), RunEventTypes.RUN_COMPLETED, completed.reply(), null);
            return completed;
        } catch (RuntimeException failure) {
            AgentRun failed = running.withStatus(
                RunStatus.FAILED,
                reply.isEmpty() ? null : reply.toString(),
                "Agent runtime failed",
                clock.instant()
            );
            runs.save(failed);
            events.append(failed.runId(), RunEventTypes.RUN_FAILED, null, failed.error());
            return failed;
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

    public List<RunEvent> events(Principal principal, String runId) {
        requireOwned(principal, runId);
        return events.list(runId);
    }
}
