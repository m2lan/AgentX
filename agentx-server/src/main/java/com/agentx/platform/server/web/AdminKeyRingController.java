package com.agentx.platform.server.web;

import com.agentx.platform.protocol.AdminKeyRingView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only count-only metadata for the active + verification admin keys.
 */
@RestController
@RequestMapping("/v1/admin/admin-keys")
public class AdminKeyRingController {

    private final AdminKeyVerifier adminKeys;

    public AdminKeyRingController(AdminKeyVerifier adminKeys) {
        this.adminKeys = adminKeys;
    }

    @GetMapping
    public AdminKeyRingView get(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        return new AdminKeyRingView(
            adminKeys.acceptedKeyCount(),
            adminKeys.verificationKeyCount()
        );
    }
}
