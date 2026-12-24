package com.agentx.platform.core.tool;

import java.util.Objects;

/**
 * A short-lived upstream credential resolved by the host for one authenticated
 * tool invocation.
 *
 * <p>The value is meant to be written to an allowlisted HTTP header. It must
 * never be logged, persisted, or included in public events or error text.</p>
 */
public final class DelegatedCredential {

    public static final int MAX_LENGTH = 8192;

    private final String value;

    public DelegatedCredential(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                "Delegated credential must be a non-blank value of at most " + MAX_LENGTH + " characters");
        }
        if (value.charAt(0) == ' ' || value.charAt(value.length() - 1) == ' ') {
            throw new IllegalArgumentException(
                "Delegated credential must not have leading or trailing whitespace");
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c > 0x7e) {
                throw new IllegalArgumentException(
                    "Delegated credential contains a character that is not safe in an HTTP header value");
            }
        }
        this.value = value;
    }

    public String value() {
        return value;
    }

    @Override
    public boolean equals(Object other) {
        return this == other
            || (other instanceof DelegatedCredential credential && value.equals(credential.value));
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return "DelegatedCredential[REDACTED]";
    }
}
