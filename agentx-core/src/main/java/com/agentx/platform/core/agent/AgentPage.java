package com.agentx.platform.core.agent;

import java.util.List;

public record AgentPage(List<AgentRecord> items, String nextCursor) {

    public AgentPage {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
