package com.agentx.platform.server.web;

import com.agentx.platform.protocol.OAuthTokenCacheView;
import com.agentx.platform.server.oauth.OAuthTokenCacheStatus;
import com.agentx.platform.server.oauth.OAuthTokenService;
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
 * Admin-only read-only token cache metadata for shared OAuth clients.
 */
@RestController
@RequestMapping("/v1/admin/oauth")
public class OAuthTokenCacheController {

    private final AdminKeyVerifier adminKeys;
    private final Environment environment;
    private final ObjectProvider<OAuthTokenService> services;

    public OAuthTokenCacheController(
        AdminKeyVerifier adminKeys,
        Environment environment,
        ObjectProvider<OAuthTokenService> services
    ) {
        this.adminKeys = adminKeys;
        this.environment = environment;
        this.services = services;
    }

    @GetMapping("/token-cache")
    public OAuthTokenCacheView tokenCache(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        boolean enabled = environment.getProperty(
            "agentx.oauth.enabled", Boolean.class, false);
        OAuthTokenService service = services.getIfAvailable();
        List<OAuthTokenCacheView.Client> clients = enabled && service != null
            ? service.runtimeStatus().stream()
                .map(OAuthTokenCacheController::client)
                .sorted(Comparator.comparing(OAuthTokenCacheView.Client::name))
                .toList()
            : List.of();
        int cached = (int) clients.stream().filter(OAuthTokenCacheView.Client::cached).count();
        return new OAuthTokenCacheView(enabled, clients.size(), cached, clients);
    }

    private static OAuthTokenCacheView.Client client(OAuthTokenCacheStatus status) {
        return new OAuthTokenCacheView.Client(
            status.clientName(), status.cached(), status.expiresAt(), status.refreshAt());
    }
}
