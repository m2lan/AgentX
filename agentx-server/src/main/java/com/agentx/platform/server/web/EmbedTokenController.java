package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.protocol.CreateEmbedTokenRequest;
import com.agentx.platform.protocol.EmbedTokenResponse;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/embed-tokens")
public class EmbedTokenController {

    private final AdminKeyVerifier adminKeys;
    private final EmbedTokenService tokens;
    private final RoleCatalog roleCatalog;

    public EmbedTokenController(
        AdminKeyVerifier adminKeys,
        EmbedTokenService tokens,
        RoleCatalog roleCatalog
    ) {
        this.adminKeys = adminKeys;
        this.tokens = tokens;
        this.roleCatalog = roleCatalog;
    }

    @PostMapping
    public EmbedTokenResponse issue(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey,
        @RequestBody CreateEmbedTokenRequest request
    ) {
        adminKeys.requireValid(adminKey);
        roleCatalog.requireAllowed(request.roles());
        EmbedTokenService.IssuedToken issued = tokens.issue(
            request.tenantId(),
            request.workspaceId(),
            request.externalUserId(),
            request.agentId(),
            request.ttlSeconds(),
            request.roles()
        );
        return new EmbedTokenResponse(issued.value(), "Bearer", issued.expiresAt());
    }
}
