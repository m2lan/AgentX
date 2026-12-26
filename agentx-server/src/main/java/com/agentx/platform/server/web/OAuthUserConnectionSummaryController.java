package com.agentx.platform.server.web;

import com.agentx.platform.core.oauth.OAuthUserConnectionStore;
import com.agentx.platform.protocol.OAuthUserConnectionSummaryView;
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
 * Admin-only aggregate OAuth user connection counts by provider.
 */
@RestController
@RequestMapping("/v1/admin/oauth/user-connections")
public class OAuthUserConnectionSummaryController {

    private final AdminKeyVerifier adminKeys;
    private final Environment environment;
    private final ObjectProvider<OAuthUserConnectionStore> stores;

    public OAuthUserConnectionSummaryController(
        AdminKeyVerifier adminKeys,
        Environment environment,
        ObjectProvider<OAuthUserConnectionStore> stores
    ) {
        this.adminKeys = adminKeys;
        this.environment = environment;
        this.stores = stores;
    }

    @GetMapping("/summary")
    public OAuthUserConnectionSummaryView summary(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        boolean enabled = environment.getProperty(
            "agentx.oauth.authorization-code.enabled", Boolean.class, false);
        OAuthUserConnectionStore store = stores.getIfAvailable();
        List<OAuthUserConnectionSummaryView.ProviderCount> providers =
            enabled && store != null
                ? store.countByProvider().stream()
                    .map(count -> new OAuthUserConnectionSummaryView.ProviderCount(
                        count.provider(), count.connections()))
                    .sorted(Comparator.comparing(
                        OAuthUserConnectionSummaryView.ProviderCount::provider))
                    .toList()
                : List.of();
        long total = providers.stream().mapToLong(
            OAuthUserConnectionSummaryView.ProviderCount::connections).sum();
        return new OAuthUserConnectionSummaryView(enabled, total, providers);
    }
}
