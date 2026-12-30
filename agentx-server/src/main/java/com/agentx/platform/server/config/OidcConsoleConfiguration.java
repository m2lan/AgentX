package com.agentx.platform.server.config;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.console.OidcAuthStateStore;
import com.agentx.platform.persistence.jdbc.JdbcOidcAuthStateStore;
import com.agentx.platform.server.console.OidcConsoleAuthProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OidcConsoleProperties.class)
public class OidcConsoleConfiguration {

    @Bean
    @DependsOn("schemaMigrator")
    OidcAuthStateStore oidcAuthStateStore(JdbcTemplate jdbc) {
        return new JdbcOidcAuthStateStore(jdbc);
    }

    @Bean
    OidcConsoleAuthProvider oidcConsoleAuthProvider(
        OidcConsoleProperties properties,
        RoleCatalog roleCatalog,
        Clock clock,
        OidcAuthStateStore stateStore
    ) {
        return new OidcConsoleAuthProvider(properties, roleCatalog, clock, stateStore);
    }
}
