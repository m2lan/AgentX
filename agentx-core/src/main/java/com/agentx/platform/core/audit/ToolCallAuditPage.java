package com.agentx.platform.core.audit;

import java.util.List;

/**
 * One page of scoped tool-call audit records. {@code nextCursor} is present
 * only when another page exists and is null on the last page.
 */
public record ToolCallAuditPage(List<ToolCallAudit> items, String nextCursor) {

    public ToolCallAuditPage {
        items = List.copyOf(items);
    }
}
