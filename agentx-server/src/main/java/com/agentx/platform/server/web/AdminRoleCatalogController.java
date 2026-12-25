package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.protocol.RoleCatalogView;
import com.agentx.platform.server.security.AdminKeyVerifier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only admin view of the configured embed-token role catalog. The
 * catalog never creates/grants roles and is not exposed via browser CORS.
 */
@RestController
@RequestMapping("/v1/admin")
public class AdminRoleCatalogController {

    private final AdminKeyVerifier adminKeys;
    private final RoleCatalog catalog;

    public AdminRoleCatalogController(AdminKeyVerifier adminKeys, RoleCatalog catalog) {
        this.adminKeys = adminKeys;
        this.catalog = catalog;
    }

    @GetMapping("/roles")
    public RoleCatalogView roles(
        @RequestHeader(name = "X-AgentX-Admin-Key", required = false) String adminKey
    ) {
        adminKeys.requireValid(adminKey);
        return new RoleCatalogView(catalog.isRestricted(), catalog.roles());
    }
}
