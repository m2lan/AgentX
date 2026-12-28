package com.agentx.platform.core.approval;

import java.util.List;

/**
 * One page of a run's approvals in (createdAt ASC, approvalId ASC) order and
 * the opaque keyset cursor for the next page when truncated.
 */
public record ToolApprovalPage(List<ToolApproval> items, String nextCursor) {
}
