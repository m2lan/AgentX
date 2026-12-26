package com.agentx.platform.server.config;

import com.agentx.platform.core.auth.RoleCatalog;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class RoleCatalogEnforcementConfiguration {

    @Bean
    ConnectorRoleCatalogValidator connectorRoleCatalogValidator(
        RoleCatalog catalog,
        ObjectProvider<HttpConnectorProperties> http,
        ObjectProvider<McpConnectorProperties> mcp,
        ObjectProvider<ConnectorAccessPolicyProperties> accessPolicy
    ) {
        return new ConnectorRoleCatalogValidator(
            catalog, http.getIfAvailable(), mcp.getIfAvailable(),
            accessPolicy.getIfAvailable());
    }
}
