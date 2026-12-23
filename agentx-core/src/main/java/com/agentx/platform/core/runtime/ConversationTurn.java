package com.agentx.platform.core.runtime;

import java.util.Objects;

/**
 * A prior user or assistant text message supplied to the runtime for context.
 * It is a platform-owned type; runtimes must adapt it to their own messages.
 */
public record ConversationTurn(ConversationRole role, String text) {

    public ConversationTurn {
        Objects.requireNonNull(role, "role");
        if (text == null) {
            throw new IllegalArgumentException("Conversation text must not be null");
        }
    }
}
