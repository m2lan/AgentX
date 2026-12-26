package com.agentx.platform.server.web;

import com.agentx.platform.protocol.OAuthConfigurationView;
import com.agentx.platform.server.config.OAuthAuthorizationCodeProperties;
import com.agentx.platform.server.config.OAuthClientsProperties;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;

/**
 * Admin-only read-only OAuth client/provider configuration catalog.
 */
@RestController
@RequestMapping("/v1/admin/oauth")
public class OAuthConfigurationController {

    private final AdminKeyVerifier adminKeys;
    private final Environment environment;
    private final ObjectProvider<OAuthClientsProperties> sharedProperties;
    private final ObjectProvider<OAuthAuthorizationCodeProperties> userProperties;

    public OAuthConfigurationController(
        AdminKeyVerifier adminKeys,
        Environment environment,
        ObjectProvider<OAuthClientsProperties> sharedProperties,
        ObjectProvider<OAuthAuthorizationCodeProperties> userProperties
    ) {
        this.adminKeys = adminKeys;
        this.environment = environment;
        this.sharedProperties = sharedProperties;
        this.userProperties = userProperties;
    }

    @GetMapping("/configuration")
    public OAuthConfigurationView configuration(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        boolean sharedEnabled = environment.getProperty(
            "agentx.oauth.enabled", Boolean.class, false);
        boolean userEnabled = environment.getProperty(
            "agentx.oauth.authorization-code.enabled", Boolean.class, false);

        OAuthClientsProperties shared = sharedProperties.getIfAvailable();
        List<OAuthConfigurationView.SharedOAuthClient> clients =
            sharedEnabled && shared != null
                ? shared.getClients().stream()
                    .map(OAuthConfigurationController::sharedClient)
                    .sorted(Comparator.comparing(OAuthConfigurationView.SharedOAuthClient::name))
                    .toList()
                : List.of();

        OAuthAuthorizationCodeProperties user = userProperties.getIfAvailable();
        List<OAuthConfigurationView.UserOAuthProvider> providers =
            userEnabled && user != null
                ? user.getProviders().stream()
                    .map(OAuthConfigurationController::userProvider)
                    .sorted(Comparator.comparing(OAuthConfigurationView.UserOAuthProvider::name))
                    .toList()
                : List.of();

        return new OAuthConfigurationView(sharedEnabled, clients, userEnabled, providers);
    }

    private static OAuthConfigurationView.SharedOAuthClient sharedClient(
        OAuthClientsProperties.Client client
    ) {
        return new OAuthConfigurationView.SharedOAuthClient(
            client.getName(),
            List.copyOf(client.getAllowedTools()),
            List.copyOf(client.getScopes()),
            configured(client.getTokenUri()),
            configured(client.getRevocationUri()),
            client.getExpirySkewSeconds(),
            client.getRequestTimeoutMs()
        );
    }

    private static OAuthConfigurationView.UserOAuthProvider userProvider(
        OAuthAuthorizationCodeProperties.Provider provider
    ) {
        return new OAuthConfigurationView.UserOAuthProvider(
            provider.getName(),
            List.copyOf(provider.getAllowedTools()),
            List.copyOf(provider.getScopes()),
            configured(provider.getAuthorizationUri()),
            configured(provider.getTokenUri()),
            configured(provider.getRevocationUri()),
            configured(provider.getRedirectUri()),
            provider.getExpirySkewSeconds(),
            provider.getRequestTimeoutMs()
        );
    }

    private static boolean configured(String value) {
        return value != null && !value.isBlank();
    }
}
