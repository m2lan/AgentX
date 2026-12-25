package com.agentx.platform.core.auth;

import com.agentx.platform.core.error.PlatformException;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Optional administrator-configured allowlist for roles written into newly
 * issued embed tokens. An empty catalog preserves the legacy unrestricted
 * role-name validation. It is not a user/role store and does not grant roles.
 */
public final class RoleCatalog {

    private static final Pattern SAFE_ROLE = Pattern.compile("^[A-Za-z][A-Za-z0-9_.:-]{0,63}$");
    private static final int MAX_ROLES = 64;

    private final List<String> roles;

    public RoleCatalog(Collection<String> allowedRoles) {
        if (allowedRoles == null || allowedRoles.isEmpty()) {
            this.roles = List.of();
            return;
        }
        TreeSet<String> sorted = new TreeSet<>();
        for (String role : allowedRoles) {
            if (role == null || !SAFE_ROLE.matcher(role).matches()) {
                throw new IllegalArgumentException(
                    "agentx.security.allowed-roles contains an invalid role name");
            }
            if (!sorted.add(role)) {
                throw new IllegalArgumentException(
                    "agentx.security.allowed-roles contains a duplicate role: " + role);
            }
        }
        if (sorted.size() > MAX_ROLES) {
            throw new IllegalArgumentException(
                "agentx.security.allowed-roles must contain at most " + MAX_ROLES + " roles");
        }
        this.roles = List.copyOf(sorted);
    }

    public boolean isRestricted() {
        return !roles.isEmpty();
    }

    public List<String> roles() {
        return roles;
    }

    public boolean allows(String role) {
        return !isRestricted() || roles.contains(role);
    }

    /**
     * Rejects a token request containing a role outside a non-empty catalog.
     */
    public void requireAllowed(Collection<String> requested) {
        if (!isRestricted() || requested == null) {
            return;
        }
        for (String role : requested) {
            if (role == null || !allows(role)) {
                throw PlatformException.invalid(
                    "requested roles are not allowed by the configured role catalog");
            }
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof RoleCatalog catalog && roles.equals(catalog.roles);
    }

    @Override
    public int hashCode() {
        return Objects.hash(roles);
    }

    @Override
    public String toString() {
        return "RoleCatalog[roles=" + roles + "]";
    }
}
