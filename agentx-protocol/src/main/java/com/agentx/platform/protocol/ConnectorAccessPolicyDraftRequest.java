package com.agentx.platform.protocol;

import java.util.List;

/**
 * Draft save request. {@code revision=0} creates the initial draft; later
 * saves must match the stored revision.
 */
public record ConnectorAccessPolicyDraftRequest(
    Long revision,
    String defaultEffect,
    List<ConnectorAccessPolicyView.RuleView> rules
) {
}
