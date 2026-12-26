package com.agentx.platform.protocol;

/**
 * Result of an explicit admin cursor reset. Delivery happens asynchronously
 * on a later scheduler tick and may duplicate already delivered metadata.
 */
public record AuditSiemReplayView(boolean reset) {
}
