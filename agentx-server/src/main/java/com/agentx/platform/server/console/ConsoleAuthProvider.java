package com.agentx.platform.server.console;

import java.util.Optional;

/**
 * Console authentication extension point. The local adapter validates
 * deployment-configured credentials; a future OIDC/SSO adapter can return the
 * same identity shape without changing session or authorization code.
 */
public interface ConsoleAuthProvider {

    Optional<ConsoleIdentity> authenticateAdmin(String username, String password);

    Optional<ConsoleIdentity> authenticateApprover(String username, String password);
}
