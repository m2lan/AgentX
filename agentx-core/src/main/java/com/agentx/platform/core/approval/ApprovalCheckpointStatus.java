package com.agentx.platform.core.approval;

/**
 * Lifecycle of a durable approval suspension point. The Run itself remains
 * RUNNING with this checkpoint marker, so existing /v1 clients and SDK
 * terminal-state checks stay compatible.
 */
public enum ApprovalCheckpointStatus {
    WAITING_APPROVAL,
    CLAIMED,
    COMPLETED,
    CANCELLED
}
