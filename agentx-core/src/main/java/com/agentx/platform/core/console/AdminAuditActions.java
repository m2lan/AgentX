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
    public static final String KB_CREATE = "kb.create";
    public static final String KB_UPDATE = "kb.update";
    public static final String KB_ARCHIVE = "kb.archive";
    public static final String KB_RESTORE = "kb.restore";
    public static final String KB_DOC_UPLOAD = "kb.doc_upload";
    public static final String KB_DOC_REINDEX = "kb.doc_reindex";
    public static final String KB_CHUNK_UPDATE = "kb.chunk_update";

    private AdminAuditActions() {
    }
}
