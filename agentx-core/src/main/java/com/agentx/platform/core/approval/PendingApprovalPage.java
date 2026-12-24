package com.agentx.platform.core.approval;

import java.util.List;

/**
 * One page of the cross-run approver queue. {@code nextCursor} is null on the
 * last page.
 */
public record PendingApprovalPage(List<ToolApproval> items, String nextCursor) {

    public PendingApprovalPage {
        items = List.copyOf(items);
    }
}
