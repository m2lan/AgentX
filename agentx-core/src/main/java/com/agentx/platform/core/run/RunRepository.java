package com.agentx.platform.core.run;

import java.util.Optional;

public interface RunRepository {

    AgentRun save(AgentRun run);

    Optional<AgentRun> findById(String runId);
}
