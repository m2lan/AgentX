package com.agentx.platform.core.console;

import java.util.List;

public record AdminAuditPage(List<AdminAuditEntry> items, String nextCursor) {

    public AdminAuditPage {
        items = List.copyOf(items);
    }
}
