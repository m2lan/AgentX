package com.agentx.platform.core.knowledge;

import java.time.Instant;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;

public record KnowledgeBase(
    String tenantId,
    String workspaceId,
    String kbId,
    String name,
    String description,
    KnowledgeBaseStatus status,
    KnowledgeChunkConfig chunkConfig,
    List<String> allowedRoles,
    String embeddingModel,
    long revision,
    Instant createdAt,
    String createdBy,
    Instant updatedAt,
    String updatedBy
) {

    private static final Pattern SAFE_ROLE =
        Pattern.compile("^[A-Za-z][A-Za-z0-9_.:-]{0,63}$");

    public KnowledgeBase {
        description = description == null ? "" : description;
        if (name == null || name.isBlank() || name.length() > 200) {
            throw new IllegalArgumentException("name must be between 1 and 200 characters");
        }
        if (description.length() > 2000) {
            throw new IllegalArgumentException("description must be at most 2000 characters");
        }
        if (embeddingModel == null || embeddingModel.isBlank()
            || embeddingModel.length() > 200) {
            throw new IllegalArgumentException("embeddingModel is required");
        }
        chunkConfig = chunkConfig == null ? KnowledgeChunkConfig.defaults() : chunkConfig;
        TreeSet<String> roles = new TreeSet<>();
        if (allowedRoles != null) {
            for (String role : allowedRoles) {
                if (role == null || role.isBlank()) {
                    throw new IllegalArgumentException("allowedRoles must not contain blanks");
                }
                String normalized = role.strip();
                if (!SAFE_ROLE.matcher(normalized).matches()) {
                    throw new IllegalArgumentException(
                        "allowedRoles contains an invalid role");
                }
                roles.add(normalized);
            }
        }
        if (roles.size() > 16) {
            throw new IllegalArgumentException("allowedRoles must contain at most 16 roles");
        }
        allowedRoles = List.copyOf(roles);
        if (revision < 1) {
            throw new IllegalArgumentException("revision must be positive");
        }
    }

    public boolean active() {
        return status == KnowledgeBaseStatus.ACTIVE;
    }
}
