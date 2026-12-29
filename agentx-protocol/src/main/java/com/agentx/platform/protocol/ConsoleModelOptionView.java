package com.agentx.platform.protocol;

/**
 * Non-sensitive console metadata for one server-configured model reference.
 */
public record ConsoleModelOptionView(
    String ref,
    String displayName,
    String description
) {
}
