package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.OAuthConfigurationView;
import com.agentx.platform.server.config.OAuthAuthorizationCodeProperties;
import com.agentx.platform.server.config.OAuthClientsProperties;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuthConfigurationControllerTest {

    private static final String ADMIN_KEY = "test-admin-key-alert-config-0001";

    @Test
    void returnsSafeSharedAndUserOAuthCatalogFieldsToAdmin() {
        OAuthClientsProperties.Client sharedClient = new OAuthClientsProperties.Client();
        sharedClient.setName("billing");
        sharedClient.setTokenUri("https://auth.example.invalid/token");
        sharedClient.setRevocationUri("https://auth.example.invalid/revoke");
        sharedClient.setClientId("test-client-id");
        sharedClient.setClientSecret("test-client-secret");
        sharedClient.setAllowedTools(List.of("billing_read"));
        sharedClient.setScopes(List.of("billing.read"));
        sharedClient.setExpirySkewSeconds(45);
        sharedClient.setRequestTimeoutMs(4000);
        OAuthClientsProperties shared = new OAuthClientsProperties();
        shared.setEnabled(true);
        shared.setClients(List.of(sharedClient));

        OAuthAuthorizationCodeProperties.Provider provider =
            new OAuthAuthorizationCodeProperties.Provider();
        provider.setName("crm");
        provider.setAuthorizationUri("https://auth.example.invalid/authorize");
        provider.setTokenUri("https://auth.example.invalid/token");
        provider.setRedirectUri("https://host.example.invalid/callback");
        provider.setClientId("test-user-client-id");
        provider.setClientSecret("test-user-client-secret");
        provider.setAllowedTools(List.of("crm_read"));
        provider.setScopes(List.of("crm.read"));
        provider.setRequestTimeoutMs(3500);
        OAuthAuthorizationCodeProperties user = new OAuthAuthorizationCodeProperties();
        user.setEnabled(true);
        user.setProviders(List.of(provider));

        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
            "agentx.oauth.enabled", "true",
            "agentx.oauth.authorization-code.enabled", "true")));
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("oauthClientsProperties", shared);
        beans.addBean("oauthAuthorizationCodeProperties", user);

        OAuthConfigurationController controller = new OAuthConfigurationController(
            new AdminKeyVerifier(ADMIN_KEY), environment,
            beans.getBeanProvider(OAuthClientsProperties.class),
            beans.getBeanProvider(OAuthAuthorizationCodeProperties.class));

        OAuthConfigurationView view = controller.configuration(ADMIN_KEY);
        assertTrue(view.sharedClientsEnabled());
        assertEquals(1, view.sharedClients().size());
        OAuthConfigurationView.SharedOAuthClient sharedView = view.sharedClients().get(0);
        assertEquals("billing", sharedView.name());
        assertEquals(List.of("billing_read"), sharedView.allowedTools());
        assertEquals(List.of("billing.read"), sharedView.scopes());
        assertTrue(sharedView.tokenUriConfigured());
        assertTrue(sharedView.revocationUriConfigured());
        assertEquals(45L, sharedView.expirySkewSeconds());
        assertEquals(4000L, sharedView.requestTimeoutMs());

        assertTrue(view.userAuthorizationEnabled());
        assertEquals(1, view.userProviders().size());
        OAuthConfigurationView.UserOAuthProvider userView = view.userProviders().get(0);
        assertEquals("crm", userView.name());
        assertTrue(userView.authorizationUriConfigured());
        assertTrue(userView.tokenUriConfigured());
        assertFalse(userView.revocationUriConfigured());
        assertTrue(userView.redirectUriConfigured());
        assertEquals(3500L, userView.requestTimeoutMs());

        OAuthConfigurationController disabled = new OAuthConfigurationController(
            new AdminKeyVerifier(ADMIN_KEY), new StandardEnvironment(),
            new StaticListableBeanFactory().getBeanProvider(OAuthClientsProperties.class),
            new StaticListableBeanFactory().getBeanProvider(OAuthAuthorizationCodeProperties.class));
        OAuthConfigurationView empty = disabled.configuration(ADMIN_KEY);
        assertFalse(empty.sharedClientsEnabled());
        assertTrue(empty.sharedClients().isEmpty());
        assertFalse(empty.userAuthorizationEnabled());
        assertTrue(empty.userProviders().isEmpty());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.configuration(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.configuration(ADMIN_KEY + "-wrong")).code());
    }
}
