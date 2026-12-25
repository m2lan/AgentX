package com.agentx.platform.server.config;

import com.agentx.platform.core.oauth.OAuthUserConnectionStore;
import com.agentx.platform.persistence.jdbc.JdbcOAuthUserConnectionStore;
import com.agentx.platform.server.oauth.OAuthAuthorizationCodeProviderConfig;
import com.agentx.platform.server.oauth.OAuthClientConfig;
import com.agentx.platform.server.oauth.OAuthTokenCipher;
import com.agentx.platform.server.oauth.OAuthUserAuthorizationService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
        Clock clock,
        ObjectProvider<OAuthClientsProperties> clientCredentialsProperties
    ) {
        List<OAuthAuthorizationCodeProviderConfig> providers = properties.toProviders();
        OAuthClientsProperties sharedClients = clientCredentialsProperties.getIfAvailable();
        if (sharedClients != null) {
            rejectSharedToolOverlap(providers, sharedClients.toClients());
        }
        return new OAuthUserAuthorizationService(
            providers, store, cipher, clock);
    }

    /**
     * A tool mapped to both a shared client-credentials client and a per-user
     * authorization-code provider would have ambiguous identity/credential
     * provenance. Fail startup instead of relying on provider order.
     */
    static void rejectSharedToolOverlap(
        List<OAuthAuthorizationCodeProviderConfig> providers,
        List<OAuthClientConfig> sharedClients
    ) {
        Set<String> sharedTools = new HashSet<>();
        for (OAuthClientConfig client : sharedClients) {
            sharedTools.addAll(client.allowedTools());
        }
        for (OAuthAuthorizationCodeProviderConfig provider : providers) {
            for (String tool : provider.allowedTools()) {
                if (sharedTools.contains(tool)) {
                    throw new IllegalArgumentException(
                        "OAuth tool is mapped to both client-credentials and per-user providers: "
                            + tool);
                }
            }
        }
    }
}
