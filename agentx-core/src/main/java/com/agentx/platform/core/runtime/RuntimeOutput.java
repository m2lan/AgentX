package com.agentx.platform.core.runtime;

/**
 * Output emitted by an agent runtime. This is the narrow port the platform
 * owns; framework event types must be adapted before crossing it.
 */
public sealed interface RuntimeOutput permits RuntimeOutput.TextDelta {

    record TextDelta(String text) implements RuntimeOutput {
    }
}
