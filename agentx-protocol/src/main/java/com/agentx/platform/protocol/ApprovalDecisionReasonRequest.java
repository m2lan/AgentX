package com.agentx.platform.protocol;

/**
 * Optional body for single approve/reject; reason is trimmed by the service
 * and a blank value is treated as not provided.
 */
public record ApprovalDecisionReasonRequest(String reason) {
}
