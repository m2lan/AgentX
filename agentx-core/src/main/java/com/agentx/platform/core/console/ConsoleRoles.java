package com.agentx.platform.core.console;

import java.util.Set;

/**
 * Fixed console role names. Approvers remain a cookie-isolated identity; an
 * administrator session never gains approval/resolution merely by being an
 * administrator.
 */
public final class ConsoleRoles {

    public static final String PLATFORM_ADMIN = "platform_admin";
    public static final String WORKSPACE_ADMIN = "workspace_admin";
    public static final String AUDITOR = "auditor";
    public static final String APPROVER = "approver";

    public static final Set<String> CONFIGURABLE_ADMIN_ROLES =
        Set.of(PLATFORM_ADMIN, WORKSPACE_ADMIN, AUDITOR, APPROVER);
    public static final Set<String> ADMIN_READERS =
        Set.of(PLATFORM_ADMIN, WORKSPACE_ADMIN, AUDITOR, APPROVER);
    public static final Set<String> AGENT_WRITERS =
        Set.of(PLATFORM_ADMIN, WORKSPACE_ADMIN);
    public static final Set<String> POLICY_WRITERS =
        Set.of(PLATFORM_ADMIN);
    public static final Set<String> AUDIT_READERS =
        Set.of(PLATFORM_ADMIN, WORKSPACE_ADMIN, AUDITOR);

    private ConsoleRoles() {
    }
}
