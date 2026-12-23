package com.agentx.platform.core.run;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class InMemoryRunRepository implements RunRepository {

    private final ConcurrentMap<String, AgentRun> runs = new ConcurrentHashMap<>();

    @Override
    public AgentRun save(AgentRun run) {
        runs.put(run.runId(), run);
        return run;
    }

    @Override
    public Optional<AgentRun> findById(String runId) {
        return Optional.ofNullable(runs.get(runId));
    }
}
