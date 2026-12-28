package com.agentx.platform.protocol;

import java.util.List;

public record AgentPageView(List<AgentSummaryView> items, String nextCursor) {
}
