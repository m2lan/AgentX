package com.agentx.platform.core.policy;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectorAccessPolicyServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-29T04:00:00Z");

    @Test
    void restrictedRoleCatalogRejectsUnknownRolesOnDraftPublishAndSimulate() {
        InMemoryPolicyVersionStore store = new InMemoryPolicyVersionStore();
        RoleCatalog catalog = new RoleCatalog(List.of("approver", "auditor"));
        ConnectorAccessPolicyService service = new ConnectorAccessPolicyService(
            store, ConnectorAccessPolicy.allowAll(), catalog, Clock.fixed(NOW, ZoneOffset.UTC));

        ConnectorAccessPolicyDefinition invalid = definitionWithRole("ghost-role");
        PlatformException draftError = assertThrows(PlatformException.class,
            () -> service.updateDraft("tenant-a", "ws-1", 0, invalid, "admin"));
        assertEquals(PlatformException.Code.INVALID_REQUEST, draftError.code());

        ConnectorToolAccess access = new ConnectorToolAccess(
            "orders_read", ToolAccessKind.READ, "tenant-a", "ws-1",
            "agent-a", "alice", Set.of("auditor"), "run-1", "sess-1");
        PlatformException simulateError = assertThrows(PlatformException.class,
            () -> service.simulate(invalid, access));
        assertEquals(PlatformException.Code.INVALID_REQUEST, simulateError.code());

        // Seed a draft containing a role that is outside the catalog (simulating
        // a draft saved before the catalog was tightened).
        store.states.put("tenant-a:ws-1", new ConnectorAccessPolicyState(
            "tenant-a", "ws-1", invalid, 1, 0, null, 0, NOW, "admin"));
        PlatformException publishError = assertThrows(PlatformException.class,
            () -> service.publish("tenant-a", "ws-1", 1, "admin"));
        assertEquals(PlatformException.Code.INVALID_REQUEST, publishError.code());

        // Allowed roles succeed across draft, publish, and simulate.
        ConnectorAccessPolicyDefinition valid = definitionWithRole("auditor");
        ConnectorAccessPolicyState saved = service.updateDraft(
            "tenant-a", "ws-1", 1, valid, "admin");
        assertEquals(2L, saved.revision());
        assertEquals(1L, service.publish("tenant-a", "ws-1", 2, "admin").version());
        assertTrue(service.simulate(valid, access));
    }

    @Test
    void unrestrictedRoleCatalogAllowsAnyValidRoleName() {
        InMemoryPolicyVersionStore store = new InMemoryPolicyVersionStore();
        ConnectorAccessPolicyService service = new ConnectorAccessPolicyService(
            store, ConnectorAccessPolicy.allowAll(), new RoleCatalog(List.of()),
            Clock.fixed(NOW, ZoneOffset.UTC));

        ConnectorAccessPolicyDefinition custom = definitionWithRole("custom_analyst");
        ConnectorAccessPolicyState saved = service.updateDraft(
            "tenant-a", "ws-1", 0, custom, "admin");
        assertEquals(1L, saved.revision());
        assertEquals(1L, service.publish("tenant-a", "ws-1", 1, "admin").version());
    }

    private static ConnectorAccessPolicyDefinition definitionWithRole(String role) {
        return new ConnectorAccessPolicyDefinition(
            ConnectorAccessDecision.ALLOW,
            List.of(new ConnectorAccessRule(
                "orders_read", ToolAccessKind.READ, ConnectorAccessDecision.ALLOW,
                Set.of(), Set.of(), Set.of(), Set.of(), Set.of(role))));
    }

    private static final class InMemoryPolicyVersionStore
        implements ConnectorAccessPolicyVersionStore {

        final Map<String, ConnectorAccessPolicyState> states = new HashMap<>();
        final Map<String, List<ConnectorAccessPolicyVersion>> versions = new HashMap<>();

        @Override
        public Optional<ConnectorAccessPolicyState> findState(String tenantId, String workspaceId) {
            return Optional.ofNullable(states.get(tenantId + ":" + workspaceId));
        }

        @Override
        public Optional<ConnectorAccessPolicyDefinition> findPublishedDefinition(
            String tenantId, String workspaceId
        ) {
            return findState(tenantId, workspaceId)
                .map(state -> state.publishedVersion() == null ? null : state.draft());
        }

        @Override
        public List<ConnectorAccessPolicyVersion> versions(String tenantId, String workspaceId) {
            return versions.getOrDefault(tenantId + ":" + workspaceId, List.of());
        }

        @Override
        public Optional<ConnectorAccessPolicyVersion> findVersion(
            String tenantId, String workspaceId, long version
        ) {
            return versions(tenantId, workspaceId).stream()
                .filter(v -> v.version() == version)
                .findFirst();
        }

        @Override
        public ConnectorAccessPolicyState updateDraft(
            String tenantId, String workspaceId, long expectedRevision,
            ConnectorAccessPolicyDefinition definition, Instant now, String actor
        ) {
            ConnectorAccessPolicyState next = new ConnectorAccessPolicyState(
                tenantId, workspaceId, definition, expectedRevision + 1, 0, null, 0, now, actor);
            states.put(tenantId + ":" + workspaceId, next);
            return next;
        }

        @Override
        public ConnectorAccessPolicyVersion publish(
            String tenantId, String workspaceId, long expectedRevision,
            Instant now, String actor
        ) {
            ConnectorAccessPolicyState state = states.get(tenantId + ":" + workspaceId);
            ConnectorAccessPolicyVersion version = new ConnectorAccessPolicyVersion(
                state.latestVersion() + 1, expectedRevision, state.draft(), now, actor);
            versions.put(tenantId + ":" + workspaceId, List.of(version));
            return version;
        }

        @Override
        public ConnectorAccessPolicyVersion rollback(
            String tenantId, String workspaceId, long targetVersion,
            Long expectedPublishedVersion, Instant now, String actor
        ) {
            throw new UnsupportedOperationException();
        }
    }
}
