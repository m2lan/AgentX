package com.agentx.platform.core.policy;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.error.PlatformException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Application service for versioned connector-access policies and pure
 * read-only simulation.
 */
public final class ConnectorAccessPolicyService {

    private static final int MAX_RULES = 200;

    private final ConnectorAccessPolicyVersionStore store;
    private final ConnectorAccessPolicy baseline;
    private final RoleCatalog roleCatalog;
    private final Clock clock;

    public ConnectorAccessPolicyService(
        ConnectorAccessPolicyVersionStore store,
        ConnectorAccessPolicy baseline,
        Clock clock
    ) {
        this(store, baseline, null, clock);
    }

    public ConnectorAccessPolicyService(
        ConnectorAccessPolicyVersionStore store,
        ConnectorAccessPolicy baseline,
        RoleCatalog roleCatalog,
        Clock clock
    ) {
        this.store = Objects.requireNonNull(store, "store");
        this.baseline = Objects.requireNonNull(baseline, "baseline");
        this.roleCatalog = roleCatalog;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public Optional<ConnectorAccessPolicyState> state(String tenantId, String workspaceId) {
        return store.findState(tenantId, workspaceId);
    }

    public List<ConnectorAccessPolicyVersion> versions(String tenantId, String workspaceId) {
        return store.versions(tenantId, workspaceId);
    }

    public ConnectorAccessPolicyVersion requireVersion(
        String tenantId,
        String workspaceId,
        long version
    ) {
        if (version < 1) {
            throw PlatformException.invalid("version must be positive");
        }
        return store.findVersion(tenantId, workspaceId, version)
            .orElseThrow(() -> PlatformException.notFound("Policy version not found"));
    }

    public ConnectorAccessPolicyState updateDraft(
        String tenantId,
        String workspaceId,
        long expectedRevision,
        ConnectorAccessPolicyDefinition definition,
        String actor
    ) {
        validateDefinition(definition);
        if (expectedRevision < 0) {
            throw PlatformException.invalid("revision must not be negative");
        }
        return store.updateDraft(
            tenantId, workspaceId, expectedRevision, definition, clock.instant(), actor);
    }

    public ConnectorAccessPolicyVersion publish(
        String tenantId,
        String workspaceId,
        long expectedRevision,
        String actor
    ) {
        if (expectedRevision < 1) {
            throw PlatformException.invalid("revision must be positive");
        }
        if (roleCatalog != null && roleCatalog.isRestricted()) {
            store.findState(tenantId, workspaceId)
                .ifPresent(state -> validateDefinition(state.draft()));
        }
        return store.publish(
            tenantId, workspaceId, expectedRevision, clock.instant(), actor);
    }

    public ConnectorAccessPolicyVersion rollback(
        String tenantId,
        String workspaceId,
        long targetVersion,
        Long expectedPublishedVersion,
        String actor
    ) {
        if (targetVersion < 1) {
            throw PlatformException.invalid("version must be positive");
        }
        return store.rollback(
            tenantId, workspaceId, targetVersion, expectedPublishedVersion,
            clock.instant(), actor);
    }

    /**
     * Evaluates the static baseline and a candidate version/draft definition
     * without mutating state and without invoking any tool. The dynamic
     * currently-active policy is not consulted; callers explicitly choose the
     * candidate definition.
     */
    public boolean simulate(
        ConnectorAccessPolicyDefinition candidate,
        ConnectorToolAccess access
    ) {
        validateDefinition(candidate);
        Objects.requireNonNull(access, "access");
        if (baseline.decide(access) == ConnectorAccessDecision.DENY) {
            return false;
        }
        return candidate.toPolicy().decide(access) == ConnectorAccessDecision.ALLOW;
    }

    private void validateDefinition(ConnectorAccessPolicyDefinition definition) {
        if (definition == null) {
            throw PlatformException.invalid("policy definition is required");
        }
        if (definition.rules().size() > MAX_RULES) {
            throw PlatformException.invalid("policy rules must contain at most " + MAX_RULES + " items");
        }
        if (roleCatalog != null && roleCatalog.isRestricted()) {
            for (ConnectorAccessRule rule : definition.rules()) {
                for (String role : rule.roles()) {
                    if (!roleCatalog.allows(role)) {
                        throw PlatformException.invalid(
                            "policy rules contain roles outside the configured role catalog");
                    }
                }
            }
        }
    }
}
