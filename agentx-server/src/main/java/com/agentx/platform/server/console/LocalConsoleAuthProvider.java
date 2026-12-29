package com.agentx.platform.server.console;

import com.agentx.platform.core.console.ConsoleRoles;
import com.agentx.platform.core.console.ConsoleSessionKind;
import com.agentx.platform.server.config.ConsoleProperties;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;
import java.util.Set;

/**
 * Deployment-configured local credential adapter. Passwords remain in
 * deployment configuration and are never persisted in sessions or audit rows.
 */
public final class LocalConsoleAuthProvider implements ConsoleAuthProvider {

    private final ConsoleProperties properties;

    public LocalConsoleAuthProvider(ConsoleProperties properties) {
        this.properties = properties;
    }

    @Override
    public Optional<ConsoleIdentity> authenticateAdmin(
        String username,
        String password
    ) {
        ConsoleIdentity matched = null;
        for (ConsoleProperties.PilotAdmin candidate : ConfiguredConsoleAdmins.all(properties)) {
            boolean usernameMatches = constantTimeEquals(
                username == null ? "" : username,
                candidate.getUsername() == null ? "" : candidate.getUsername());
            boolean passwordMatches = constantTimeEquals(
                password == null ? "" : password,
                candidate.getPassword() == null ? "" : candidate.getPassword());
            if (usernameMatches && passwordMatches) {
                matched = new ConsoleIdentity(
                    ConsoleSessionKind.ADMIN,
                    candidate.getUsername(),
                    candidate.getTenantId(),
                    candidate.getWorkspaceId(),
                    "",
                    "",
                    ConfiguredConsoleAdmins.roles(properties, candidate));
            }
        }
        return Optional.ofNullable(matched);
    }

    @Override
    public Optional<ConsoleIdentity> authenticateApprover(
        String username,
        String password
    ) {
        ConsoleIdentity matched = null;
        for (ConsoleProperties.PilotApprover candidate : properties.getApprovers()) {
            boolean usernameMatches = constantTimeEquals(
                username == null ? "" : username,
                candidate.getUsername() == null ? "" : candidate.getUsername());
            boolean passwordMatches = constantTimeEquals(
                password == null ? "" : password,
                candidate.getPassword() == null ? "" : candidate.getPassword());
            if (usernameMatches && passwordMatches) {
                matched = new ConsoleIdentity(
                    ConsoleSessionKind.APPROVER,
                    candidate.getUsername(),
                    candidate.getTenantId(),
                    candidate.getWorkspaceId(),
                    candidate.getAgentId(),
                    candidate.getExternalUserId(),
                    Set.of(ConsoleRoles.APPROVER));
            }
        }
        return Optional.ofNullable(matched);
    }

    private static boolean constantTimeEquals(String left, String right) {
        return MessageDigest.isEqual(digest(left), digest(right));
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
