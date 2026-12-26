package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.protocol.EmbedSigningKeysView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only read-only metadata for the embed token signing key ring.
 * This never returns secret material or issues/verifies a token.
 */
@RestController
@RequestMapping("/v1/admin/embed-keys")
public class EmbedSigningKeysController {

    private final AdminKeyVerifier adminKeys;
    private final EmbedTokenService tokens;

    public EmbedSigningKeysController(
        AdminKeyVerifier adminKeys,
        EmbedTokenService tokens
    ) {
        this.adminKeys = adminKeys;
        this.tokens = tokens;
    }

    @GetMapping
    public EmbedSigningKeysView get(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        return new EmbedSigningKeysView(
            tokens.activeKeyId(),
            tokens.verificationKeyIds()
        );
    }
}
