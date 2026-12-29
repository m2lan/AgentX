package com.agentx.platform.protocol;

import java.util.List;

/**
 * Console view of the scoped draft, current published version and full
 * immutable version history.
 */
public record ConsoleConnectorAccessPolicyView(
    ConnectorAccessPolicyStateView state,
    ConnectorAccessPolicyVersionView published,
    List<ConnectorAccessPolicyVersionView> versions
) {
    public ConsoleConnectorAccessPolicyView {
        versions = versions == null ? List.of() : List.copyOf(versions);
    }
}
