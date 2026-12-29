package com.agentx.platform.core.knowledge;

public enum DocumentStatus {
    PENDING,
    PARSING,
    CHUNKING,
    INDEXING,
    READY,
    FAILED;

    public boolean active() {
        return this == PENDING || this == PARSING || this == CHUNKING || this == INDEXING;
    }
}
