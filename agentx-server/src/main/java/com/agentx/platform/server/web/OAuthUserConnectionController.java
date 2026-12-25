package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.protocol.OAuthAuthorizationCompleteRequest;
import com.agentx.platform.protocol.OAuthAuthorizationStartView;
import com.agentx.platform.protocol.OAuthUserConnectionView;
import com.agentx.platform.server.oauth.OAuthUserAuthorizationService;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Host-mediated per-user OAuth authorization-code endpoints. Every operation
 * requires the embed bearer token; provider name and principal scope are
 * resolved server-side and never taken from the model or an OAuth callback
 * query without the state binding.
 */
@RestController
@RequestMapping("/v1/oauth/user-connections")
@ConditionalOnProperty(
    prefix = "agentx.oauth.authorization-code",
    name = "enabled",
    havingValue = "true"
)
public class OAuthUserConnectionController {

    private final RequestAuthentication authentication;
    private final OAuthUserAuthorizationService service;

    public OAuthUserConnectionController(
        RequestAuthentication authentication,
        OAuthUserAuthorizationService service
    ) {
        this.authentication = authentication;
        this.service = service;
    }

    @PostMapping("/{provider}/authorize")
    public OAuthAuthorizationStartView authorize(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable("provider") String provider
    ) {
        return service.startAuthorization(principal(authorization), provider);
    }

    @PostMapping("/{provider}/complete")
    public OAuthUserConnectionView complete(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable("provider") String provider,
        @RequestBody OAuthAuthorizationCompleteRequest request
    ) {
        return service.completeAuthorization(
            principal(authorization), provider, request.state(), request.code());
    }

    @GetMapping
    public List<OAuthUserConnectionView> list(
        @RequestHeader(name = "Authorization", required = false) String authorization
    ) {
        return service.listConnections(principal(authorization));
    }

    @PostMapping("/{provider}/revoke")
    public OAuthUserConnectionView revoke(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable("provider") String provider
    ) {
        return service.revoke(principal(authorization), provider);
    }

    private Principal principal(String authorization) {
        return authentication.requirePrincipal(authorization);
    }
}
