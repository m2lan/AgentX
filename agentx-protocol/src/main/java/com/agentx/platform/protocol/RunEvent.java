package com.agentx.platform.protocol;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One entry in the public run event stream.
 *
 * <p>{@code sequence} is monotonic within a run. Event types are stable wire
 * names defined by {@link RunEventTypes}; do not expose framework event class
 * names here.</p>
 */
public record RunEvent(
    String runId,
    long sequence,
    String type,
    Instant occurredAt,
    String text,
    String error,
    Map<String, Object> data
) {

    public RunEvent {
        data = data == null
            ? null
            : Collections.unmodifiableMap(new LinkedHashMap<>(data));
    }

    public RunEvent(
        String runId,
        long sequence,
        String type,
        Instant occurredAt,
        String text,
        String error
    ) {
        this(runId, sequence, type, occurredAt, text, error, null);
    }
}
