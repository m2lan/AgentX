package com.agentx.platform.core.agent;

/**
 * Managed Agent lifecycle. Archived Agents reject new Runs but retain their
 * versions, historical Runs and audit rows.
 */
public enum AgentStatus {
    ACTIVE,
    ARCHIVED
}
