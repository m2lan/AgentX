package com.agentx.platform.core.agent;

/**
 * Current agent draft together with its latest immutable published version.
 */
public record AgentDetail(AgentRecord record, AgentVersion published) {
}
