package com.agentx.platform.server.config;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.server.console.OidcConsoleAuthProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OidcConsoleProperties.class)
public class OidcConsoleConfiguration {

    @Bean
    OidcConsoleAuthProvider oidcConsoleAuthProvider(
        OidcConsoleProperties properties,
        RoleCatalog roleCatalog,
        Clock clock
    ) {
        return new OidcConsoleAuthProvider(properties, roleCatalog, clock);
    }
}
