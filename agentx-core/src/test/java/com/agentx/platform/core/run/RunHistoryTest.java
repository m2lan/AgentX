package com.agentx.platform.core.run;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.runtime.ConversationRole;
import com.agentx.platform.core.runtime.ConversationTurn;
import com.agentx.platform.core.runtime.RuntimeOutput;
import com.agentx.platform.core.runtime.RuntimeRequest;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.InMemorySessionRepository;
import com.agentx.platform.core.session.SessionService;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunHistoryTest {

    private static final Principal ALICE = new Principal(
        "tenant-a", "workspace-1", "alice", "agent-1", "embed",
        Instant.parse("2026-12-24T00:00:00Z"));

    @Test
    void laterRunsSeeOnlyEarlierSuccessfulExchangesInChronologicalOrder() {
        Fixture fixture = new Fixture();
        List<RuntimeRequest> requests = new ArrayList<>();
        AgentRuntime runtime = request -> {
            requests.add(request);
            return "fail".equals(request.input())
                ? Flux.error(new IllegalStateException("provider failed"))
                : Flux.just(new RuntimeOutput.TextDelta("answer-" + request.input()));
        };
        RunService service = fixture.service(runtime);

        AgentRun first = fixture.run(service, "one", fixture.session.sessionId());
        AgentRun failed = fixture.run(service, "fail", fixture.session.sessionId());
        fixture.cancelQueued(service, fixture.session.sessionId(), "cancelled");
        AgentRun third = fixture.run(service, "three", fixture.session.sessionId());

        assertEquals(RunStatus.SUCCEEDED, first.status());
        assertEquals(RunStatus.FAILED, failed.status());
        assertEquals(RunStatus.SUCCEEDED, third.status());
        assertEquals(List.of(), requests.get(0).history());
        assertEquals(List.of(
            new ConversationTurn(ConversationRole.USER, "one"),
            new ConversationTurn(ConversationRole.ASSISTANT, "answer-one")
        ), requests.get(1).history());
        assertEquals(List.of(
            new ConversationTurn(ConversationRole.USER, "one"),
            new ConversationTurn(ConversationRole.ASSISTANT, "answer-one")
        ), requests.get(2).history());
    }

    @Test
    void historyIsScopedToTheCurrentSession() {
        Fixture fixture = new Fixture();
        List<RuntimeRequest> requests = new ArrayList<>();
        AgentRuntime runtime = request -> {
            requests.add(request);
            return Flux.just(new RuntimeOutput.TextDelta("ok"));
        };
        RunService service = fixture.service(runtime);
        String otherSession = fixture.sessions.create(ALICE, "other", null).sessionId();

        fixture.run(service, "home-one", fixture.session.sessionId());
        fixture.run(service, "other-one", otherSession);
        fixture.run(service, "home-two", fixture.session.sessionId());

        assertEquals(0, requests.get(1).history().size());
        assertEquals(List.of(
            new ConversationTurn(ConversationRole.USER, "home-one"),
            new ConversationTurn(ConversationRole.ASSISTANT, "ok")
        ), requests.get(2).history());
    }

    @Test
    void aLaterRunCompletedAfterThisRunWasCreatedIsNotHistory() {
        Fixture fixture = new Fixture();
        List<RuntimeRequest> requests = new ArrayList<>();
        AgentRuntime runtime = request -> {
            requests.add(request);
            return Flux.just(new RuntimeOutput.TextDelta("reply"));
        };
        RunService service = fixture.service(runtime);

        fixture.clock.advance(Duration.ofMillis(10));
        AgentRun currentQueued = service.start(
            ALICE, fixture.session.sessionId(), "current", null).run();
        fixture.run(service, "later", fixture.session.sessionId());
        AgentRun claimed = service.claimForExecution(
            currentQueued.runId(), "history-worker", fixture.clock.instant().plusSeconds(60));
        AgentRun current = service.executeClaimed(claimed, "history-worker");

        assertEquals(RunStatus.SUCCEEDED, current.status());
        assertEquals(0, requests.get(0).history().size());
        // "later" was completed after "current" was created, so it is not a prior turn.
        assertEquals(0, requests.get(1).history().size());
    }

    @Test
    void historyRespectsMaxCharsWithoutSkippingNewerTurns() {
        Fixture fixture = new Fixture();
        List<RuntimeRequest> requests = new ArrayList<>();
        AgentRuntime runtime = request -> {
            requests.add(request);
            return Flux.just(new RuntimeOutput.TextDelta("B".repeat(10)));
        };
        RunService service = fixture.service(runtime, new ConversationHistoryPolicy(10, 30));

        fixture.run(service, "A".repeat(10), fixture.session.sessionId());
        fixture.run(service, "C".repeat(10), fixture.session.sessionId());
        fixture.run(service, "E".repeat(10), fixture.session.sessionId());

        // The newest exchange costs 20 chars; the older one would exceed 30.
        assertEquals(List.of(
            new ConversationTurn(ConversationRole.USER, "C".repeat(10)),
            new ConversationTurn(ConversationRole.ASSISTANT, "B".repeat(10))
        ), requests.get(2).history());
    }

    @Test
    void historyRespectsMaxRunsAndCanBeDisabled() {
        Fixture fixture = new Fixture();
        List<RuntimeRequest> requests = new ArrayList<>();
        AgentRuntime runtime = request -> {
            requests.add(request);
            return Flux.just(new RuntimeOutput.TextDelta("reply-" + request.input()));
        };
        RunService service = fixture.service(runtime, new ConversationHistoryPolicy(2, 100_000));

        fixture.run(service, "one", fixture.session.sessionId());
        fixture.run(service, "two", fixture.session.sessionId());
        fixture.run(service, "three", fixture.session.sessionId());
        fixture.run(service, "four", fixture.session.sessionId());

        List<ConversationTurn> fourthHistory = requests.get(3).history();
        assertEquals(4, fourthHistory.size());
        assertEquals("two", fourthHistory.get(0).text());
        assertEquals("three", fourthHistory.get(2).text());
        assertEquals("four", requests.get(3).input());
        assertEquals(List.of(), requests.get(0).history());

        RunService disabled = fixture.service(runtime, new ConversationHistoryPolicy(0, 0));
        fixture.run(disabled, "five", fixture.session.sessionId());
        assertEquals(List.of(), requests.get(4).history());
    }

    private static final class Fixture {

        private final MutableClock clock = new MutableClock(Instant.parse("2026-12-23T08:00:00Z"));
        private final SessionService sessions = new SessionService(
            new InMemorySessionRepository(), clock);
        private final InMemoryRunStore runs = new InMemoryRunStore();
        private final AgentSession session = sessions.create(ALICE, "history", null);

        private RunService service(AgentRuntime runtime) {
            return service(runtime, ConversationHistoryPolicy.defaults());
        }

        private RunService service(
            AgentRuntime runtime,
            ConversationHistoryPolicy policy
        ) {
            return new RunService(sessions, runs, runtime, clock, policy);
        }

        private AgentRun run(RunService service, String message, String sessionId) {
            clock.advance(Duration.ofMillis(10));
            AgentRun queued = service.start(ALICE, sessionId, message, null).run();
            AgentRun claimed = service.claimForExecution(
                queued.runId(), "history-worker", clock.instant().plusSeconds(60));
            return service.executeClaimed(claimed, "history-worker");
        }

        private void cancelQueued(RunService service, String sessionId, String message) {
            clock.advance(Duration.ofMillis(10));
            AgentRun queued = service.start(ALICE, sessionId, message, null).run();
            service.cancel(ALICE, queued.runId());
        }
    }

    private static final class MutableClock extends Clock {

        private Instant now;
        private final ZoneId zone = ZoneOffset.UTC;

        private MutableClock(Instant now) {
            this.now = now;
        }

        private void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(now);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
