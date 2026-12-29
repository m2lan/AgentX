package com.agentx.platform.core.execution;

import java.util.List;

/**
 * One page of the newest-first execution ledger. {@code nextCursor} is null on
 * the last page.
 */
public record WriteExecutionPage(List<WriteExecutionRecord> items, String nextCursor) {

    public WriteExecutionPage {
        items = List.copyOf(items);
    }
}
