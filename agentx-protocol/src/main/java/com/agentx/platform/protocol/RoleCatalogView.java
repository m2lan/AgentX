package com.agentx.platform.protocol;

import java.util.List;

/**
 * Read-only, admin-key view of the optional embed-token role catalog.
 */
public record RoleCatalogView(boolean restricted, List<String> roles) {
}
