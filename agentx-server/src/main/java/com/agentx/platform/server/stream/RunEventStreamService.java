package com.agentx.platform.server.stream;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.protocol.RunEvent;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * SSE delivery with database replay plus bounded polling for new events.
 *
 * <p>Polling keeps the first implementation independent from a process-local
 * broker and therefore safe across replicas. A later optimization can replace
 * the wake-up mechanism with Postgres NOTIFY or a message broker without
 * changing SSE event IDs or payloads.</p>
 */
@Service
public class RunEventStreamService {

    private final RunService runs;
    private final long pollIntervalMs;
    private final ExecutorService streams = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "agentx-run-sse");
        thread.setDaemon(true);
        return thread;
    });

    public RunEventStreamService(
        RunService runs,
        @Value("${agentx.stream.poll-interval-ms:100}") long pollIntervalMs
    ) {
        if (pollIntervalMs < 10) {
            throw new IllegalArgumentException("agentx.stream.poll-interval-ms must be at least 10");
        }
        this.runs = runs;
        this.pollIntervalMs = pollIntervalMs;
    }

    public SseEmitter open(Principal principal, String runId, long afterSequence) {
        return open(principal, runId, afterSequence, null);
    }

    public SseEmitter open(
        Principal principal,
        String runId,
        long afterSequence,
        String requestedType
    ) {
        if (afterSequence < 0) {
            throw new IllegalArgumentException("afterSequence must not be negative");
        }
        runs.requireOwned(principal, runId);
        String eventType = null;
        if (requestedType != null) {
            eventType = requestedType.strip();
            if (eventType.isEmpty() || eventType.length() > 64) {
                throw PlatformException.invalid(
                    "type filter must be between 1 and 64 characters");
            }
        }
        SseEmitter emitter = new SseEmitter(0L);
        AtomicBoolean closed = new AtomicBoolean(false);
        AtomicLong cursor = new AtomicLong(afterSequence);
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> closed.set(true));
        emitter.onError(error -> closed.set(true));
        String typeFilter = eventType;
        streams.submit(() -> pump(principal, runId, emitter, closed, cursor, typeFilter));
        return emitter;
    }

    private void pump(
        Principal principal,
        String runId,
        SseEmitter emitter,
        AtomicBoolean closed,
        AtomicLong cursor,
        String typeFilter
    ) {
        try {
            emitter.send(SseEmitter.event().comment("connected"));
            while (!closed.get()) {
                // Read state before events: state and its terminal event commit
                // atomically. Once a terminal state is observed, replay sees
                // every event needed for that terminal transition.
                AgentRun run = runs.requireOwned(principal, runId);
                List<RunEvent> events = runs.eventsAfter(principal, runId, cursor.get());
                for (RunEvent event : events) {
                    if (typeFilter == null || typeFilter.equals(event.type())) {
                        emitter.send(SseEmitter.event()
                            .id(Long.toString(event.sequence()))
                            .data(event));
                    }
                    cursor.set(event.sequence());
                }
                if (run.status().isTerminal()) {
                    emitter.complete();
                    return;
                }
                Thread.sleep(pollIntervalMs);
            }
            emitter.complete();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            emitter.complete();
        } catch (IOException | IllegalStateException disconnected) {
            closed.set(true);
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
                // The servlet container has already ended this request.
            }
        } catch (RuntimeException error) {
            closed.set(true);
            try {
                emitter.completeWithError(error);
            } catch (RuntimeException ignored) {
                // The response may already be committed or closed.
            }
        }
    }

    @PreDestroy
    void stop() {
        streams.shutdownNow();
    }
}
