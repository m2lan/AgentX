package com.agentx.platform.core.tool;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DelegatedCredentialTest {

    private static final String SYNTHETIC_TOKEN = "Bearer unit-test-delegated-token-0123456789";

    @Test
    void acceptsAPrintableSingleLineHeaderValueWithoutExposingItInToString() {
        DelegatedCredential credential = new DelegatedCredential(SYNTHETIC_TOKEN);

        assertEquals(SYNTHETIC_TOKEN, credential.value());
        assertEquals(new DelegatedCredential(SYNTHETIC_TOKEN), credential);
        assertFalse(credential.toString().contains("unit-test"));
        assertFalse(credential.toString().contains("Bearer"));
    }

    @Test
    void rejectsBlankMultilineNonAsciiAndOversizedValues() {
        assertThrows(IllegalArgumentException.class, () -> new DelegatedCredential(null));
        assertThrows(IllegalArgumentException.class, () -> new DelegatedCredential(""));
        assertThrows(IllegalArgumentException.class, () -> new DelegatedCredential("   "));
        assertThrows(IllegalArgumentException.class,
            () -> new DelegatedCredential("Bearer token\r\nX-Injected: yes"));
        assertThrows(IllegalArgumentException.class,
            () -> new DelegatedCredential("Bearer token\n"));
        assertThrows(IllegalArgumentException.class,
            () -> new DelegatedCredential("Bearer t\u00e9st"));
        assertThrows(IllegalArgumentException.class,
            () -> new DelegatedCredential(" " + SYNTHETIC_TOKEN));
        assertThrows(IllegalArgumentException.class,
            () -> new DelegatedCredential(SYNTHETIC_TOKEN + " "));
        assertThrows(IllegalArgumentException.class,
            () -> new DelegatedCredential("a".repeat(DelegatedCredential.MAX_LENGTH + 1)));
    }

    @Test
    void emptyProviderNeverInventsACredential() {
        ToolInvocationContext context = new ToolInvocationContext(
            "run_1", "sess_1", "tenant-a", "workspace-1", "alice", "agent-1");

        Optional<DelegatedCredential> credential =
            DelegatedCredentialProvider.none().credentialFor(context, "lookup_customer");

        assertTrue(credential.isEmpty());
    }

    @Test
    void combineFallsThroughOnlyOnEmptyAndPropagatesProviderFailures() {
        ToolInvocationContext context = new ToolInvocationContext(
            "run_1", "sess_1", "tenant-a", "workspace-1", "alice", "agent-1");
        DelegatedCredential second = new DelegatedCredential("Bearer second");
        AtomicInteger fallbackCalls = new AtomicInteger();
        DelegatedCredentialProvider combined = DelegatedCredentialProvider.combine(List.of(
            (ctx, tool) -> Optional.empty(),
            (ctx, tool) -> Optional.of(second)
        ));

        assertEquals(second, combined.credentialFor(context, "lookup_customer").orElseThrow());
        assertEquals(Optional.empty(),
            DelegatedCredentialProvider.combine(List.of((ctx, tool) -> Optional.empty()))
                .credentialFor(context, "lookup_customer"));

        DelegatedCredentialProvider failing = DelegatedCredentialProvider.combine(List.of(
            (ctx, tool) -> {
                throw new IllegalStateException("per-user lookup failed");
            },
            (ctx, tool) -> {
                fallbackCalls.incrementAndGet();
                return Optional.of(second);
            }
        ));
        assertThrows(IllegalStateException.class,
            () -> failing.credentialFor(context, "lookup_customer"),
            "an exception must not silently fall through to another scope's credential");
        assertEquals(0, fallbackCalls.get());
    }
}
