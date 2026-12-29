package com.agentx.platform.core.console;

/**
 * Fixed action names used by admin-operation audit records.
 */
public final class AdminAuditActions {

    public static final String LOGIN = "login";
    public static final String LOGOUT = "logout";
    public static final String AGENT_CREATE = "agent.create";
    public static final String AGENT_UPDATE_DRAFT = "agent.update_draft";
    public static final String AGENT_PUBLISH = "agent.publish";
    public static final String AGENT_RESTORE_VERSION = "agent.restore_version";
    public static final String AGENT_ARCHIVE = "agent.archive";
    public static final String AGENT_RESTORE = "agent.restore";
    public static final String POLICY_CHANGE = "policy.change";
    public static final String EXECUTION_RESOLVE = "execution.resolve";

    private AdminAuditActions() {
    }
}
