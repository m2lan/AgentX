package com.agentx.platform.core.knowledge.search;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Server-resolved retrieval authorization scope. Every field is derived from
 * the authenticated Run and its pinned Agent version, never from model tool
 * arguments.
 */
public record KnowledgeSearchScope(
    String tenantId,
    String workspaceId,
    Set<String> roles,
    Set<String> kbIds
) {

    private static final Pattern SAFE_ROLE =
        Pattern.compile("^[A-Za-z][A-Za-z0-9_.:-]{0,63}$");

    public KnowledgeSearchScope {
        if (tenantId == null || tenantId.isBlank()
            || workspaceId == null || workspaceId.isBlank()) {
            throw new IllegalArgumentException("tenantId and workspaceId are required");
        }
        TreeSet<String> roleSet = new TreeSet<>();
        if (roles != null) {
            for (String role : roles) {
                if (role == null || !SAFE_ROLE.matcher(role).matches()) {
                    throw new IllegalArgumentException("roles contains an invalid role");
                }
                roleSet.add(role);
            }
        }
        roles = Set.copyOf(roleSet);
        LinkedHashSet<String> kbSet = new LinkedHashSet<>();
        if (kbIds != null) {
            kbIds.stream().filter(id -> id != null && !id.isBlank())
                .sorted().forEach(kbSet::add);
        }
        if (kbSet.size() > 16) {
            throw new IllegalArgumentException("At most 16 knowledge bases can be searched");
        }
        kbIds = Set.copyOf(kbSet);
    }

    public List<String> sortedKbIds() {
        return kbIds.stream().sorted().toList();
    }

    public List<String> sortedRoles() {
        return roles.stream().sorted().toList();
    }
}
