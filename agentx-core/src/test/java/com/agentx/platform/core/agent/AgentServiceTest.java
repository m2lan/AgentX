package com.agentx.platform.core.agent;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.knowledge.KnowledgeBindingValidator;
import com.agentx.platform.core.runtime.AgentRunConfiguration;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-28T08:00:00Z");

    private final InMemoryStore store = new InMemoryStore();
    private final AgentService service = new AgentService(
        store,
        (tenant, workspace, agent) -> List.of(
            new ReadOnlyToolCatalog.Entry("orders_read", "http", true),
            new ReadOnlyToolCatalog.Entry("mcp_echo", "mcp", true),
            new ReadOnlyToolCatalog.Entry("refund_write", "http", false)),
        Set.of("default"),
        Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void createAndUpdateDraftAreScopedAndSorted() {
        AgentDetail created = service.create(
            "tenant-a", "workspace-1", "agent-a", "admin",
            input("Support", List.of("mcp_echo", "orders_read", "orders_read")));
        assertEquals(1, created.record().draft().revision());
        assertEquals(List.of("mcp_echo", "orders_read"), created.record().draft().tools());
        assertNull(created.published());
        assertFalse(created.record().hasUnpublishedChanges());

        AgentDetail other = service.create(
            "tenant-b", "workspace-1", "agent-a", "admin",
            input("Other tenant", List.of()));
        assertEquals("Other tenant", other.record().draft().name());
        assertEquals("Support", service.detail(
            "tenant-a", "workspace-1", "agent-a").record().draft().name());

        AgentDetail updated = service.updateDraft(
            "tenant-a", "workspace-1", "agent-a", 1, "editor",
            input("Support 2", List.of("orders_read")));
        assertEquals(2, updated.record().draft().revision());
        assertEquals("editor", updated.record().draft().updatedBy());

        PlatformException stale = assertThrows(PlatformException.class, () ->
            service.updateDraft(
                "tenant-a", "workspace-1", "agent-a", 1, "editor",
                input("Stale", List.of())));
        assertEquals(PlatformException.Code.CONFLICT, stale.code());
        assertEquals("Support 2", service.detail(
            "tenant-a", "workspace-1", "agent-a").record().draft().name());
        assertEquals(PlatformException.Code.NOT_FOUND, assertThrows(
            PlatformException.class,
            () -> service.detail("tenant-a", "workspace-1", "missing")).code());
    }

    @Test
    void publishCreatesImmutableVersionsAndRestoreCopiesToDraft() {
        service.create(
            "tenant-a", "workspace-1", "agent-a", "admin",
            input("One", List.of("orders_read")));
        AgentVersion v1 = service.publish(
            "tenant-a", "workspace-1", "agent-a", 1, "publisher");
        assertEquals(1, v1.version());
        assertEquals(1, v1.sourceRevision());
        assertEquals("One", v1.name());
        assertEquals("admin", service.detail(
            "tenant-a", "workspace-1", "agent-a").record().createdBy());
        assertEquals("publisher", v1.publishedBy());

        PlatformException duplicate = assertThrows(PlatformException.class, () ->
            service.publish("tenant-a", "workspace-1", "agent-a", 1, "publisher"));
        assertEquals(PlatformException.Code.CONFLICT, duplicate.code());

        service.updateDraft(
            "tenant-a", "workspace-1", "agent-a", 1, "editor",
            input("Two", List.of("mcp_echo")));
        AgentVersion v2 = service.publish(
            "tenant-a", "workspace-1", "agent-a", 2, "publisher");
        assertEquals(2, v2.version());
        assertEquals("Two", v2.name());
        assertEquals(List.of("mcp_echo"), v2.tools());
        AgentDetail detail = service.detail("tenant-a", "workspace-1", "agent-a");
        assertEquals(2, detail.published().version());
        assertTrue(detail.record().hasUnpublishedChanges() == false);

        service.updateDraft(
            "tenant-a", "workspace-1", "agent-a", 2, "editor",
            input("Three", List.of("orders_read", "mcp_echo")));
        assertEquals(3, service.detail(
            "tenant-a", "workspace-1", "agent-a").record().draft().revision());
        assertTrue(service.detail(
            "tenant-a", "workspace-1", "agent-a").record().hasUnpublishedChanges());

        AgentDetail restored = service.restoreVersionToDraft(
            "tenant-a", "workspace-1", "agent-a", 1, 3, "editor");
        assertEquals("One", restored.record().draft().name());
        assertEquals(4, restored.record().draft().revision());
        assertEquals(2, restored.published().version());
        AgentVersion v3 = service.publish(
            "tenant-a", "workspace-1", "agent-a", 4, "publisher");
        assertEquals(3, v3.version());
        assertEquals("One", v3.name());
        assertEquals(3, service.versions("tenant-a", "workspace-1", "agent-a").size());
        assertEquals(List.of(3L, 2L, 1L), service.versions(
            "tenant-a", "workspace-1", "agent-a").stream()
            .map(AgentVersion::version).toList());
    }

    @Test
    void publishRejectsWriteOrRemovedToolsWithoutCreatingVersion() {
        service.create(
            "tenant-a", "workspace-1", "agent-a", "admin",
            input("Unsafe", List.of("refund_write")));
        PlatformException writeTool = assertThrows(PlatformException.class, () ->
            service.publish("tenant-a", "workspace-1", "agent-a", 1, "publisher"));
        assertEquals(PlatformException.Code.INVALID_REQUEST, writeTool.code());
        assertEquals(0, store.versions("tenant-a", "workspace-1", "agent-a").size());

        service.updateDraft(
            "tenant-a", "workspace-1", "agent-a", 1, "admin",
            input("Removed", List.of("missing_read")));
        assertEquals(PlatformException.Code.INVALID_REQUEST, assertThrows(
            PlatformException.class,
            () -> service.publish("tenant-a", "workspace-1", "agent-a", 2, "publisher")).code());

        AgentService emptyCatalog = new AgentService(
            store, ReadOnlyToolCatalog.none(), Set.of("default"),
            Clock.fixed(NOW, ZoneOffset.UTC));
        PlatformException unavailable = assertThrows(PlatformException.class, () ->
            emptyCatalog.publish("tenant-a", "workspace-1", "agent-a", 2, "publisher"));
        assertEquals(PlatformException.Code.INVALID_REQUEST, unavailable.code());
    }

    @Test
    void validatesDraftInputAndPaginatesAgents() {
        for (String id : List.of("agent-a", "agent-b", "agent-c")) {
            service.create(
                "tenant-a", "workspace-1", id, "admin", input(id, List.of()));
        }
        PlatformException duplicate = assertThrows(PlatformException.class, () ->
            service.create("tenant-a", "workspace-1", "agent-a", "admin", input("x", List.of())));
        assertEquals(PlatformException.Code.CONFLICT, duplicate.code());

        assertEquals(List.of("agent-c", "agent-b", "agent-a"),
            service.list("tenant-a", "workspace-1", 10, null).items().stream()
                .map(AgentRecord::agentId).toList());
        AgentPage first = service.list("tenant-a", "workspace-1", 1, null);
        assertEquals(1, first.items().size());
        assertNotNull(first.nextCursor());
        AgentPage second = service.list("tenant-a", "workspace-1", 1, first.nextCursor());
        assertEquals("agent-b", second.items().get(0).agentId());

        for (AgentDraftInput invalid : List.of(
            new AgentDraftInput("", "d", "p", "default", List.of()),
            new AgentDraftInput("n", "d", "p", "other", List.of()),
            new AgentDraftInput("n", "d", "p", "default", List.of("bad name")),
            new AgentDraftInput("n", "d", " ", "default", List.of())
        )) {
            assertEquals(PlatformException.Code.INVALID_REQUEST, assertThrows(
                PlatformException.class,
                () -> service.create(
                    "tenant-a", "workspace-1", "agent-new", "admin", invalid)).code());
        }
        assertEquals(PlatformException.Code.INVALID_REQUEST, assertThrows(
            PlatformException.class,
            () -> service.list("tenant-a", "workspace-1", 0, null)).code());
        assertEquals(PlatformException.Code.INVALID_REQUEST, assertThrows(
            PlatformException.class,
            () -> service.list("tenant-a", "workspace-1", 10, "not-a-cursor")).code());
    }

    @Test
    void knowledgeBindingsAreNormalizedPinnedAndValidatedOnPublish() {
        List<String> assignableChecks = new ArrayList<>();
        List<String> publishChecks = new ArrayList<>();
        KnowledgeBindingValidator validator = new KnowledgeBindingValidator() {
            @Override
            public List<String> requireBindable(
                String tenantId, String workspaceId, List<String> kbIds
            ) {
                publishChecks.add(tenantId + "/" + workspaceId + ":" + kbIds);
                return kbIds;
            }

            @Override
            public List<String> requireAssignable(
                String tenantId, String workspaceId, List<String> kbIds
            ) {
                assignableChecks.add(tenantId + "/" + workspaceId + ":" + kbIds);
                return kbIds;
            }
        };
        AgentService bindingService = new AgentService(
            store,
            (tenant, workspace, agent) -> List.of(
                new ReadOnlyToolCatalog.Entry("orders_read", "http", true)),
            Set.of("default"),
            Clock.fixed(NOW, ZoneOffset.UTC),
            validator);

        AgentDetail created = bindingService.create(
            "tenant-a", "workspace-1", "kb-agent", "admin",
            new AgentDraftInput(
                "KB", "d", "Use knowledge", "default",
                List.of("orders_read"), List.of("kb_b", "kb_a", "kb_b"),
                6, 0.2, 6_000));
        assertEquals(List.of("kb_a", "kb_b"),
            created.record().draft().knowledgeBaseIds());
        assertEquals(1, assignableChecks.size());

        AgentVersion version = bindingService.publish(
            "tenant-a", "workspace-1", "kb-agent", 1, "publisher");
        assertEquals(List.of("kb_a", "kb_b"), version.knowledgeBaseIds());
        AgentRunConfiguration runConfiguration = version.runConfiguration();
        assertEquals(Set.of("kb_a", "kb_b"), runConfiguration.knowledgeBaseIds());
        assertEquals(6, runConfiguration.knowledgeTopK());
        assertEquals(0.2, runConfiguration.knowledgeMinScore(), 0.0001);
        assertEquals(6_000, runConfiguration.knowledgeMaxContextChars());
        assertEquals(1, publishChecks.size());

        bindingService.updateDraft(
            "tenant-a", "workspace-1", "kb-agent", 1, "editor",
            new AgentDraftInput(
                "KB", "d", "Use knowledge", "default",
                List.of("orders_read"), List.of("kb_a", "kb_b"),
                5, 0.1, 4_000));
        assertEquals(1, assignableChecks.size(),
            "unchanged bindings are not re-assigned");
    }

    private static AgentDraftInput input(String name, List<String> tools) {
        return new AgentDraftInput(name, "description", "You are " + name, "default", tools);
    }

    private static final class InMemoryStore implements AgentDefinitionStore {

        private final Map<String, AgentRecord> records = new HashMap<>();
        private final Map<String, List<AgentVersion>> versions = new HashMap<>();

        private static String key(String tenant, String workspace, String agent) {
            return tenant + "\n" + workspace + "\n" + agent;
        }

        @Override
        public synchronized AgentRecord create(AgentRecord initial) {
            String key = key(initial.tenantId(), initial.workspaceId(), initial.agentId());
            if (records.containsKey(key)) {
                throw new PlatformException(
                    PlatformException.Code.CONFLICT, "Agent already exists");
            }
            records.put(key, initial);
            versions.put(key, new ArrayList<>());
            return initial;
        }

        @Override
        public synchronized Optional<AgentRecord> find(
            String tenantId, String workspaceId, String agentId
        ) {
            return Optional.ofNullable(records.get(key(tenantId, workspaceId, agentId)));
        }

        @Override
        public synchronized List<AgentRecord> list(
            String tenantId, String workspaceId, Instant beforeUpdatedAt,
            String beforeAgentId, int limit
        ) {
            return records.values().stream()
                .filter(record -> record.tenantId().equals(tenantId)
                    && record.workspaceId().equals(workspaceId))
                .filter(record -> beforeUpdatedAt == null
                    || record.draft().updatedAt().isBefore(beforeUpdatedAt)
                    || (record.draft().updatedAt().equals(beforeUpdatedAt)
                        && record.agentId().compareTo(beforeAgentId) < 0))
                .sorted(Comparator.comparing((AgentRecord record) -> record.draft().updatedAt())
                    .reversed()
                    .thenComparing(AgentRecord::agentId, Comparator.reverseOrder()))
                .limit(limit)
                .toList();
        }

        @Override
        public synchronized Optional<AgentVersion> latestVersion(
            String tenantId, String workspaceId, String agentId
        ) {
            List<AgentVersion> values =
                versions.getOrDefault(key(tenantId, workspaceId, agentId), List.of());
            return values.stream().max(Comparator.comparingLong(AgentVersion::version));
        }

        @Override
        public synchronized Optional<AgentVersion> findVersion(
            String tenantId, String workspaceId, String agentId, long version
        ) {
            return versions.getOrDefault(key(tenantId, workspaceId, agentId), List.of())
                .stream().filter(item -> item.version() == version).findFirst();
        }

        @Override
        public synchronized List<AgentVersion> versions(
            String tenantId, String workspaceId, String agentId
        ) {
            return versions.getOrDefault(key(tenantId, workspaceId, agentId), List.of())
                .stream()
                .sorted(Comparator.comparingLong(AgentVersion::version).reversed())
                .toList();
        }

        @Override
        public synchronized AgentRecord updateDraft(
            String tenantId, String workspaceId, String agentId,
            long expectedRevision, AgentDraftInput input, Instant now, String actor
        ) {
            String key = key(tenantId, workspaceId, agentId);
            AgentRecord existing = records.get(key);
            if (existing == null) {
                throw PlatformException.notFound("Agent not found");
            }
            if (existing.draft().revision() != expectedRevision) {
                throw new PlatformException(
                    PlatformException.Code.CONFLICT, "Agent draft has been modified; reload and retry");
            }
            AgentDraft draft = new AgentDraft(
                input.name(), input.description(), input.systemPrompt(), input.modelRef(),
                input.tools(), existing.draft().revision() + 1, now, actor,
                input.knowledgeBaseIds(), input.knowledgeTopK(),
                input.knowledgeMinScore(), input.knowledgeMaxContextChars());
            AgentRecord updated = new AgentRecord(
                existing.tenantId(), existing.workspaceId(), existing.agentId(), draft,
                existing.latestVersion(), existing.publishedVersion(),
                existing.publishedRevision(), existing.createdAt(), existing.createdBy());
            records.put(key, updated);
            return updated;
        }

        @Override
        public synchronized AgentVersion publish(
            String tenantId, String workspaceId, String agentId,
            long expectedRevision, Instant now, String actor
        ) {
            String key = key(tenantId, workspaceId, agentId);
            AgentRecord existing = records.get(key);
            if (existing == null) {
                throw PlatformException.notFound("Agent not found");
            }
            if (existing.draft().revision() != expectedRevision) {
                throw new PlatformException(
                    PlatformException.Code.CONFLICT, "Agent draft has been modified; reload and retry");
            }
            if (existing.publishedRevision() == expectedRevision) {
                throw new PlatformException(
                    PlatformException.Code.CONFLICT, "Agent draft revision is already published");
            }
            long nextVersion = existing.latestVersion() + 1;
            AgentRecord updated = new AgentRecord(
                existing.tenantId(), existing.workspaceId(), existing.agentId(),
                existing.draft(), nextVersion, nextVersion, expectedRevision,
                existing.createdAt(), existing.createdBy());
            records.put(key, updated);
            AgentVersion version = new AgentVersion(
                nextVersion, expectedRevision, existing.draft().name(),
                existing.draft().description(), existing.draft().systemPrompt(),
                existing.draft().modelRef(), existing.draft().tools(), now, actor,
                existing.draft().knowledgeBaseIds(),
                existing.draft().knowledgeTopK(),
                existing.draft().knowledgeMinScore(),
                existing.draft().knowledgeMaxContextChars());
            versions.computeIfAbsent(key, ignored -> new ArrayList<>()).add(version);
            return version;
        }
    }
}
