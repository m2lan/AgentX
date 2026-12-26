package com.agentx.platform.core.session;

import java.util.List;

public record SessionPage(List<AgentSession> items, String nextCursor) {

    public SessionPage {
        items = List.copyOf(items);
    }
}
