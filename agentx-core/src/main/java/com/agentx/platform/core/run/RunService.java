package com.agentx.platform.core.run;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEvent;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
    private final RunStore runs;
    private final AgentRuntime runtime;
    private final Clock clock;
    private final Duration runtimeTimeout;

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock
    ) {
        this(sessions, runs, runtime, clock, DEFAULT_RUNTIME_TIMEOUT);
    }

    public RunService(
        SessionService sessions,
        RunStore runs,
        AgentRuntime runtime,
        Clock clock,
        Duration runtimeTimeout
    ) {
        this.sessions = sessions;
        this.runs = runs;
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
            startedAt,
            null
        );
        AgentRun run = runs.create(queued);
        AgentRun running = runs.markRunning(run.runId(), clock.instant());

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
        List<RuntimeOutput> outputs = new ArrayList<>();
        List<Instant> outputTimes = new ArrayList<>();
        try {
            runtime.stream(request)
                .timeout(runtimeTimeout)
                .doOnNext(output -> {
                    outputs.add(output);
                    outputTimes.add(clock.instant());
                })
                .blockLast();
        } catch (RuntimeException failure) {
            String partialReply = appendTextDeltas(run.runId(), outputs, outputTimes);
            return runs.fail(
                run.runId(),
                partialReply.isEmpty() ? null : partialReply,
                "Agent runtime failed",
                clock.instant()
            );
        }

        String reply = appendTextDeltas(run.runId(), outputs, outputTimes);
        if (reply.isEmpty()) {
            return runs.fail(
                run.runId(),
                null,
                "Agent runtime produced no reply",
                clock.instant()
            );
        }
        return runs.succeed(run.runId(), reply, clock.instant());
    }

    private String appendTextDeltas(String runId, List<RuntimeOutput> outputs, List<Instant> outputTimes) {
        StringBuilder reply = new StringBuilder();
        for (int i = 0; i < outputs.size(); i++) {
            if (outputs.get(i) instanceof RuntimeOutput.TextDelta delta
                && delta.text() != null
                && !delta.text().isEmpty()) {
                reply.append(delta.text());
                runs.appendMessageDelta(runId, delta.text(), outputTimes.get(i));
            }
        }
        return reply.toString();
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
        return runs.events(runId);
    }
}
