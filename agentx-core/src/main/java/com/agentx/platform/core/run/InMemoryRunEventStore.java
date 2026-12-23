package com.agentx.platform.core.run;

import com.agentx.platform.protocol.RunEvent;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Development-only event journal. It is deliberately behind a port: durable
 * storage is required before a deployment is treated as production.
 */
public final class InMemoryRunEventStore implements RunEventStore {

    private final ConcurrentMap<String, List<RunEvent>> events = new ConcurrentHashMap<>();
    private final Clock clock;

    public InMemoryRunEventStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public RunEvent append(String runId, String type, String text, String error) {
        List<RunEvent> runEvents = events.computeIfAbsent(
            runId, ignored -> Collections.synchronizedList(new ArrayList<>()));
        synchronized (runEvents) {
            long sequence = runEvents.size() + 1L;
            RunEvent event = new RunEvent(runId, sequence, type, clock.instant(), text, error);
            runEvents.add(event);
            return event;
        }
    }

    @Override
    public List<RunEvent> list(String runId) {
        List<RunEvent> runEvents = events.get(runId);
        if (runEvents == null) {
            return List.of();
        }
        synchronized (runEvents) {
            return List.copyOf(runEvents);
        }
    }
}
