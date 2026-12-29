package com.agentx.platform.server.console;

import com.agentx.platform.core.console.ConsoleRoles;
import com.agentx.platform.server.config.ConsoleProperties;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Resolves the multi-admin list while preserving the legacy singleton
 * {@code agentx.console.admin.*} configuration as a platform-admin migration
 * path.
 */
public final class ConfiguredConsoleAdmins {

    private ConfiguredConsoleAdmins() {
    }

    public static List<ConsoleProperties.PilotAdmin> all(ConsoleProperties properties) {
        if (!properties.getAdmins().isEmpty()) {
            return List.copyOf(properties.getAdmins());
        }
        return List.of(properties.getAdmin());
    }

    public static boolean legacySingleton(ConsoleProperties properties) {
        return properties.getAdmins().isEmpty();
    }

    public static Set<String> roles(
        ConsoleProperties properties,
        ConsoleProperties.PilotAdmin admin
    ) {
        if (legacySingleton(properties) && admin.getRoles().isEmpty()) {
            return Set.of(ConsoleRoles.PLATFORM_ADMIN);
        }
        return Set.copyOf(new TreeSet<>(admin.getRoles()));
    }
}
