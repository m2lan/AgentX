package com.agentx.platform.protocol;

import java.util.List;

/**
 * Per-item results for a batch decision request. The HTTP status stays 200
 * when the request is well formed, even when individual items report a
 * not-found, forbidden or conflict error.
 */
public record ApprovalBatchResponse(
    List<ApprovalBatchResultView> results
) {
}
