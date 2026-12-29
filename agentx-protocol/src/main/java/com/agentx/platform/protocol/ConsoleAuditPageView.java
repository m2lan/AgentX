package com.agentx.platform.protocol;

import java.util.List;

public record ConsoleAuditPageView(
    List<ConsoleAuditEntryView> items,
    String nextCursor
) {
    public ConsoleAuditPageView {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
