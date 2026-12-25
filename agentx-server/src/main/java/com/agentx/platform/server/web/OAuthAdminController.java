package com.agentx.platform.server.web;

import com.agentx.platform.protocol.OAuthRevocationView;
import com.agentx.platform.server.oauth.OAuthTokenService;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Host-backend-only OAuth client administration. Admin credentials are never
 * available to browser embeds through the CORS allowlist.
 */
@RestController
@RequestMapping("/v1/oauth/clients")
@ConditionalOnProperty(prefix = "agentx.oauth", name = "enabled", havingValue = "true")
public class OAuthAdminController {

    private final AdminKeyVerifier adminKeys;
    private final OAuthTokenService tokens;

    public OAuthAdminController(AdminKeyVerifier adminKeys, OAuthTokenService tokens) {
        this.adminKeys = adminKeys;
        this.tokens = tokens;
    }

    @PostMapping("/{clientName}/revoke")
    public OAuthRevocationView revoke(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey,
        @PathVariable("clientName") String clientName
    ) {
        adminKeys.requireValid(adminKey);
        tokens.revoke(clientName);
        return new OAuthRevocationView(clientName, true);
    }
}
