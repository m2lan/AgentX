package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.oauth.OAuthProviderConnectionCount;
import com.agentx.platform.core.oauth.OAuthUserConnectionStore;
import com.agentx.platform.protocol.OAuthUserConnectionSummaryView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OAuthUserConnectionSummaryControllerTest {

    private static final String ADMIN_KEY = "test-admin-key-alert-config-0001";

    @Test
    void returnsAggregateCountsWithoutPrincipalDataAndRequiresAdmin() {
        OAuthUserConnectionStore store = (OAuthUserConnectionStore) Proxy.newProxyInstance(
            OAuthUserConnectionStore.class.getClassLoader(),
            new Class<?>[]{OAuthUserConnectionStore.class},
            (proxy, method, args) -> {
                if (method.getName().equals("countByProvider")) {
                    return List.of(
                        new OAuthProviderConnectionCount("crm", 2),
                        new OAuthProviderConnectionCount("billing", 1));
                }
                throw new UnsupportedOperationException(method.getName());
            });
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource(
            "test", Map.of("agentx.oauth.authorization-code.enabled", "true")));
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("oauthUserConnectionStore", store);
        OAuthUserConnectionSummaryController controller =
            new OAuthUserConnectionSummaryController(
                new AdminKeyVerifier(ADMIN_KEY), environment,
                beans.getBeanProvider(OAuthUserConnectionStore.class));

        OAuthUserConnectionSummaryView view = controller.summary(ADMIN_KEY);
        assertTrue(view.enabled());
        assertEquals(3L, view.totalConnections());
        assertEquals(List.of("billing", "crm"),
            view.providers().stream().map(
                OAuthUserConnectionSummaryView.ProviderCount::provider).toList());
        assertEquals(1L, view.providers().get(0).connections());
        assertEquals(2L, view.providers().get(1).connections());

        OAuthUserConnectionSummaryController disabled =
            new OAuthUserConnectionSummaryController(
                new AdminKeyVerifier(ADMIN_KEY), new StandardEnvironment(),
                new StaticListableBeanFactory().getBeanProvider(OAuthUserConnectionStore.class));
        OAuthUserConnectionSummaryView empty = disabled.summary(ADMIN_KEY);
        assertFalse(empty.enabled());
        assertEquals(0L, empty.totalConnections());
        assertTrue(empty.providers().isEmpty());

        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class, () -> controller.summary(null)).code());
        assertEquals(PlatformException.Code.UNAUTHENTICATED,
            assertThrows(PlatformException.class,
                () -> controller.summary(ADMIN_KEY + "-wrong")).code());
    }
}
