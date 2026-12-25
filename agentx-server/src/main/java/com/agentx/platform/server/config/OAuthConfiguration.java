package com.agentx.platform.server.config;

import com.agentx.platform.server.oauth.OAuthTokenService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Wires OAuth client-credentials token acquisition only when explicitly
 * enabled. OAuthTokenService is a DelegatedCredentialProvider and is combined
 * with any host providers by the connector configuration.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "agentx.oauth", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(OAuthClientsProperties.class)
public class OAuthConfiguration {

    @Bean
    OAuthTokenService oauthTokenService(OAuthClientsProperties properties, Clock clock) {
        return new OAuthTokenService(properties.toClients(), clock);
    }
}
