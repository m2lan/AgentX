package com.agentx.platform.server.config;

import com.agentx.platform.core.oauth.OAuthUserConnectionStore;
import com.agentx.platform.persistence.jdbc.JdbcOAuthUserConnectionStore;
import com.agentx.platform.server.oauth.OAuthTokenCipher;
import com.agentx.platform.server.oauth.OAuthUserAuthorizationService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

/**
 * Wires the per-user OAuth authorization-code flow only when explicitly
 * enabled. The resulting service is a DelegatedCredentialProvider and is
 * combined with host/client-credentials providers by the connectors.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
    prefix = "agentx.oauth.authorization-code",
    name = "enabled",
    havingValue = "true"
)
@EnableConfigurationProperties(OAuthAuthorizationCodeProperties.class)
public class OAuthAuthorizationCodeConfiguration {

    @Bean
    @DependsOn("schemaMigrator")
    OAuthUserConnectionStore oauthUserConnectionStore(JdbcTemplate jdbc) {
        return new JdbcOAuthUserConnectionStore(jdbc);
    }

    @Bean
    OAuthTokenCipher oauthTokenCipher(OAuthAuthorizationCodeProperties properties) {
        return new OAuthTokenCipher(properties.getEncryptionKey());
    }

    @Bean
    OAuthUserAuthorizationService oauthUserAuthorizationService(
        OAuthAuthorizationCodeProperties properties,
        OAuthUserConnectionStore store,
        OAuthTokenCipher cipher,
        Clock clock
    ) {
        return new OAuthUserAuthorizationService(
            properties.toProviders(), store, cipher, clock);
    }
}
