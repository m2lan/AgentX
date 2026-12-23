package com.agentx.platform.core.run;

import com.agentx.platform.protocol.RunEvent;

import java.util.List;

public interface RunEventStore {

    RunEvent append(String runId, String type, String text, String error);

    List<RunEvent> list(String runId);
}
