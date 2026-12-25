package com.agentx.platform.core.tool;

import java.util.List;
import java.util.Optional;

/**
 * Host-supplied port that resolves an upstream credential for the authenticated
 * caller of one tool invocation.
 *
 * <p>The provider must scope its lookup by the trusted
 * {@link ToolInvocationContext} (tenant, workspace, user, agent, run) and the
 * platform-defined tool name, and must never fall back to a shared connector
 * token. Returning an empty result means the call must fail without contacting
 * the upstream system.</p>
 *
 * <p>Implementations may be called concurrently for different runs and users,
 * so they must be thread-safe and must not reuse one caller's credential for
 * another context.</p>
 */
@FunctionalInterface
public interface DelegatedCredentialProvider {

    Optional<DelegatedCredential> credentialFor(ToolInvocationContext context, String toolName);

    static DelegatedCredentialProvider none() {
        return (context, toolName) -> Optional.empty();
    }

    /**
     * Tries providers in order and returns the first non-empty credential.
     * Empty results fall through to the next provider, but a provider
     * exception is propagated (never swallowed) so a failed per-user lookup
     * cannot silently fall back to a shared or differently scoped credential.
     */
    static DelegatedCredentialProvider combine(List<DelegatedCredentialProvider> providers) {
        List<DelegatedCredentialProvider> ordered = List.copyOf(providers);
        if (ordered.isEmpty()) {
            return none();
        }
        if (ordered.size() == 1) {
            return ordered.get(0);
        }
        return (context, toolName) -> {
            for (DelegatedCredentialProvider provider : ordered) {
                Optional<DelegatedCredential> credential =
                    provider.credentialFor(context, toolName);
                if (credential != null && credential.isPresent()) {
                    return credential;
                }
            }
            return Optional.empty();
        };
    }
}
