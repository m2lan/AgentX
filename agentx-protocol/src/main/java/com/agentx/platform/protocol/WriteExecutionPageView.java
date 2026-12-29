package com.agentx.platform.protocol;

import java.util.List;

/**
 * One keyset page of the newest-first write execution ledger.
 */
public record WriteExecutionPageView(
    List<WriteExecutionView> items,
    String nextCursor
) {
    public WriteExecutionPageView {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
