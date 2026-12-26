package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.OAuthTokenCacheView;
import com.agentx.platform.server.config.OAuthClientsProperties;
import com.agentx.platform.server.oauth.OAuthClientConfig;
import com.agentx.platform.server.oauth.OAuthTokenService;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuthTokenCacheControllerTest {

    private static final String ADMIN_KEY = "test-admin-key-alert-config-0001";

    @Test
    void reportsEmptyCacheAndHonorsAdminAndEnabledConfiguration() {
        OAuthTokenService service = new OAuthTokenService(
            List.of(new OAuthClientConfig(
                "billing",
                "https://auth.example.invalid/token",
                null,
                "test-client-id",
                "test-client-secret",
                List.of("billing.read"),
                List.of("billing_read"),
                30,
                2000)),
            Clock.systemUTC());
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource(
            "test", Map.of("agentx.oauth.enabled", "true")));
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("oauthTokenService", service);
        OAuthTokenCacheController controller = new OAuthTokenCacheController(
            new AdminKeyVerifier(ADMIN_KEY),
            environment,
            beans.getBeanProvider(OAuthTokenService.class));

        OAuthTokenCacheView view = controller.tokenCache(ADMIN_KEY);
        assertTrue(view.enabled());
        assertEquals(1, view.clientCount());
        assertEquals(0, view.cachedClientCount());
        assertEquals("billing", view.clients().get(0).name());
        assertFalse(view.clients().get(0).cached());

        OAuthTokenCacheController disabled = new OAuthTokenCacheController(
            new AdminKeyVerifier(ADMIN_KEY),
            new StandardEnvironment(),
            new StaticListableBeanFactory().getBeanProvider(OAuthTokenService.class));
        OAuthTokenCacheView empty = disabled.tokenCache(ADMIN_KEY);
        assertFalse(empty.enabled());
        assertEquals(0, empty.clientCount());
        assertEquals(0, empty.cachedClientCount());
        assertTrue(empty.clients().isEmpty());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.tokenCache(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.tokenCache(ADMIN_KEY + "-wrong")).code());
    }
}
