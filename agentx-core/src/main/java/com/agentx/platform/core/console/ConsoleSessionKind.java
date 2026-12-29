package com.agentx.platform.core.console;

/**
 * Cookie-isolated console session families. Administrators and approvers never
 * share a session row, cookie name or credential.
 */
public enum ConsoleSessionKind {
    ADMIN,
    APPROVER
}
