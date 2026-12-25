package com.agentx.platform.server.config;

import com.agentx.platform.core.tool.DelegatedCredentialProvider;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

/**
 * Combines every host/connector credential provider bean in Spring order.
 * Providers that return empty fall through; exceptions propagate.
 */
final class CredentialProviderWiring {

    private CredentialProviderWiring() {
    }

    static DelegatedCredentialProvider combine(
        ObjectProvider<DelegatedCredentialProvider> providers
    ) {
        List<DelegatedCredentialProvider> available = providers.orderedStream().toList();
        return available.isEmpty() ? null : DelegatedCredentialProvider.combine(available);
    }
}
