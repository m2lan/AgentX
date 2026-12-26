package com.agentx.platform.core.run;

import java.util.List;

public record RunPage(List<AgentRun> items, String nextCursor) {

    public RunPage {
        items = List.copyOf(items);
    }
}
