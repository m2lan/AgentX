package com.agentx.platform.core.agent;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.knowledge.KnowledgeBindingValidator;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Application service for managed agent definitions. Scope comes from the
 * authenticated caller's server-side session; all business validation lives
 * here rather than in a controller. Prompts are never logged.
 */
public final class AgentService {

    private static final Pattern AGENT_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
    private static final Pattern TOOL_NAME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_-]{0,63}$");
    private static final Pattern KB_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$");
    private static final int MAX_NAME = 200;
    private static final int MAX_DESCRIPTION = 2_000;
    private static final int MAX_PROMPT = 20_000;
    private static final int MAX_TOOLS = 64;
    private static final int DEFAULT_PAGE_LIMIT = 50;
    private static final int MAX_PAGE_LIMIT = 200;

    private final AgentDefinitionStore store;
    private final ReadOnlyToolCatalog toolCatalog;
    private final Set<String> modelRefs;
    private final Clock clock;
    private final KnowledgeBindingValidator knowledgeBindings;

    public AgentService(
        AgentDefinitionStore store,
        ReadOnlyToolCatalog toolCatalog,
        Set<String> modelRefs,
        Clock clock
    ) {
        this(store, toolCatalog, modelRefs, clock, KnowledgeBindingValidator.none());
    }

    public AgentService(
        AgentDefinitionStore store,
        ReadOnlyToolCatalog toolCatalog,
        Set<String> modelRefs,
        Clock clock,
        KnowledgeBindingValidator knowledgeBindings
    ) {
        this.store = Objects.requireNonNull(store, "store");
        this.toolCatalog = toolCatalog == null ? ReadOnlyToolCatalog.none() : toolCatalog;
        if (modelRefs == null || modelRefs.isEmpty()) {
            throw new IllegalArgumentException("modelRefs must not be empty");
        }
        this.modelRefs = Set.copyOf(modelRefs);
        this.clock = Objects.requireNonNull(clock, "clock");
        this.knowledgeBindings = Objects.requireNonNull(
            knowledgeBindings, "knowledgeBindings");
    }

    public Set<String> modelRefs() {
        return modelRefs;
    }

    public AgentPage list(
        String tenantId,
        String workspaceId,
        Integer requestedLimit,
        String cursor
    ) {
        int limit = requestedLimit == null ? DEFAULT_PAGE_LIMIT : requestedLimit;
        if (limit < 1 || limit > MAX_PAGE_LIMIT) {
            throw PlatformException.invalid(
                "limit must be between 1 and " + MAX_PAGE_LIMIT);
        }
        AgentCursor after = cursor == null ? null : AgentCursor.decode(cursor);
        List<AgentRecord> found = store.list(
            tenantId,
            workspaceId,
            after == null ? null : after.updatedAt(),
            after == null ? null : after.agentId(),
            limit + 1
        );
        boolean hasMore = found.size() > limit;
        List<AgentRecord> page = hasMore ? found.subList(0, limit) : found;
        String nextCursor = hasMore ? AgentCursor.encode(page.get(page.size() - 1)) : null;
        return new AgentPage(page, nextCursor);
    }

    public AgentDetail detail(String tenantId, String workspaceId, String agentId) {
        requireAgentIdForLookup(agentId);
        AgentRecord record = store.find(tenantId, workspaceId, agentId)
            .orElseThrow(() -> PlatformException.notFound("Agent not found"));
        return detailOf(record);
    }

    public AgentDetail create(
        String tenantId,
        String workspaceId,
        String agentId,
        String actor,
        AgentDraftInput input
    ) {
        if (agentId == null || !AGENT_ID.matcher(agentId).matches()) {
            throw PlatformException.invalid(
                "agentId must start with a letter or digit and contain at most 64 letters, digits, '.', '_' or '-'");
        }
        AgentDraftInput normalized = normalize(input);
        if (!normalized.knowledgeBaseIds().isEmpty()) {
            knowledgeBindings.requireAssignable(
                tenantId, workspaceId, normalized.knowledgeBaseIds());
        }
        Instant now = clock.instant();
        AgentDraft draft = new AgentDraft(
            normalized.name(),
            normalized.description(),
            normalized.systemPrompt(),
            normalized.modelRef(),
            normalized.tools(),
            1L,
            now,
            actor,
            normalized.knowledgeBaseIds(),
            normalized.knowledgeTopK(),
            normalized.knowledgeMinScore(),
            normalized.knowledgeMaxContextChars()
        );
        AgentRecord created = store.create(new AgentRecord(
            tenantId, workspaceId, agentId, draft, 0L, null, 0L, now, actor));
        return new AgentDetail(created, null);
    }

    public AgentDetail updateDraft(
        String tenantId,
        String workspaceId,
        String agentId,
        long expectedRevision,
        String actor,
        AgentDraftInput input
    ) {
        requireRevision(expectedRevision);
        requireAgentIdForLookup(agentId);
        AgentDraftInput normalized = normalize(input);
        AgentRecord current = store.find(tenantId, workspaceId, agentId)
            .orElseThrow(() -> PlatformException.notFound("Agent not found"));
        if (!current.draft().knowledgeBaseIds().equals(normalized.knowledgeBaseIds())) {
            knowledgeBindings.requireAssignable(
                tenantId, workspaceId, normalized.knowledgeBaseIds());
        }
        AgentRecord updated = store.updateDraft(
            tenantId,
            workspaceId,
            agentId,
            expectedRevision,
            normalized,
            clock.instant(),
            actor
        );
        return detailOf(updated);
    }

    public AgentVersion publish(
        String tenantId,
        String workspaceId,
        String agentId,
        long expectedRevision,
        String actor
    ) {
        requireRevision(expectedRevision);
        AgentDetail detail = detail(tenantId, workspaceId, agentId);
        AgentRecord record = detail.record();
        if (record.draft().revision() != expectedRevision) {
            throw conflict("Agent draft has been modified; reload and retry");
        }
        if (record.publishedVersion() != null
            && record.publishedRevision() == expectedRevision) {
            throw conflict("Agent draft revision is already published");
        }
        Set<String> available = toolCatalog.availableReadOnlyNames(
            tenantId, workspaceId, agentId);
        for (String tool : record.draft().tools()) {
            if (!available.contains(tool)) {
                throw PlatformException.invalid(
                    "Read-only tool is not available in this scope: " + tool);
            }
        }
        knowledgeBindings.requireBindable(
            tenantId, workspaceId, record.draft().knowledgeBaseIds());
        return store.publish(
            tenantId,
            workspaceId,
            agentId,
            expectedRevision,
            clock.instant(),
            actor
        );
    }

    public List<AgentVersion> versions(String tenantId, String workspaceId, String agentId) {
        requireAgentIdForLookup(agentId);
        if (store.find(tenantId, workspaceId, agentId).isEmpty()) {
            throw PlatformException.notFound("Agent not found");
        }
        return store.versions(tenantId, workspaceId, agentId);
    }

    /**
     * Copies an old immutable version into the mutable draft. The caller still
     * has to publish the resulting draft revision to roll back a served version.
     */
    public AgentDetail restoreVersionToDraft(
        String tenantId,
        String workspaceId,
        String agentId,
        long version,
        long expectedRevision,
        String actor
    ) {
        requireRevision(expectedRevision);
        if (version < 1) {
            throw PlatformException.invalid("version must be positive");
        }
        requireAgentIdForLookup(agentId);
        AgentVersion source = store.findVersion(tenantId, workspaceId, agentId, version)
            .orElseThrow(() -> PlatformException.notFound("Agent version not found"));
        AgentDetail current = detail(tenantId, workspaceId, agentId);
        if (!current.record().draft().knowledgeBaseIds().equals(source.knowledgeBaseIds())) {
            knowledgeBindings.requireAssignable(
                tenantId, workspaceId, source.knowledgeBaseIds());
        }
        AgentDraftInput input = normalize(new AgentDraftInput(
            source.name(),
            source.description(),
            source.systemPrompt(),
            source.modelRef(),
            source.tools(),
            source.knowledgeBaseIds(),
            source.knowledgeTopK(),
            source.knowledgeMinScore(),
            source.knowledgeMaxContextChars()
        ));
        AgentRecord updated = store.updateDraft(
            tenantId,
            workspaceId,
            agentId,
            expectedRevision,
            input,
            clock.instant(),
            actor
        );
        return detailOf(updated);
    }

    public AgentDetail archive(
        String tenantId,
        String workspaceId,
        String agentId,
        String actor
    ) {
        return changeStatus(tenantId, workspaceId, agentId, AgentStatus.ARCHIVED, actor);
    }

    public AgentDetail restore(
        String tenantId,
        String workspaceId,
        String agentId,
        String actor
    ) {
        return changeStatus(tenantId, workspaceId, agentId, AgentStatus.ACTIVE, actor);
    }

    private AgentDetail changeStatus(
        String tenantId,
        String workspaceId,
        String agentId,
        AgentStatus status,
        String actor
    ) {
        requireAgentIdForLookup(agentId);
        AgentRecord updated = store.updateStatus(
            tenantId, workspaceId, agentId, status, clock.instant(), actor);
        return detailOf(updated);
    }

    private AgentDetail detailOf(AgentRecord record) {
        AgentVersion published = null;
        if (record.publishedVersion() != null) {
            published = store.findVersion(
                record.tenantId(),
                record.workspaceId(),
                record.agentId(),
                record.publishedVersion()
            ).orElse(null);
        }
        return new AgentDetail(record, published);
    }

    private AgentDraftInput normalize(AgentDraftInput input) {
        if (input == null) {
            throw PlatformException.invalid("Agent draft body is required");
        }
        String name = input.name() == null ? "" : input.name().trim();
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw PlatformException.invalid("name must not be blank and must be at most 200 characters");
        }
        String description = input.description() == null ? "" : input.description().trim();
        if (description.length() > MAX_DESCRIPTION) {
            throw PlatformException.invalid("description must be at most 2000 characters");
        }
        String prompt = input.systemPrompt();
        if (prompt == null || prompt.isBlank()) {
            throw PlatformException.invalid("systemPrompt must not be blank");
        }
        if (prompt.length() > MAX_PROMPT) {
            throw PlatformException.invalid("systemPrompt must be at most 20000 characters");
        }
        String modelRef = input.modelRef() == null ? "" : input.modelRef().trim();
        if (modelRef.isEmpty() || !modelRefs.contains(modelRef)) {
            throw PlatformException.invalid("modelRef is not available");
        }
        if (input.tools() == null) {
            throw PlatformException.invalid("tools must be a list");
        }
        TreeSet<String> sorted = new TreeSet<>();
        for (String raw : input.tools()) {
            String tool = raw == null ? "" : raw.trim();
            if (!TOOL_NAME.matcher(tool).matches()) {
                throw PlatformException.invalid("tools contains an invalid tool name");
            }
            sorted.add(tool);
        }
        if (sorted.size() > MAX_TOOLS) {
            throw PlatformException.invalid("tools must contain at most 64 unique names");
        }
        TreeSet<String> knowledgeBaseIds = new TreeSet<>();
        if (input.knowledgeBaseIds() == null) {
            throw PlatformException.invalid("knowledgeBaseIds must be a list");
        }
        for (String raw : input.knowledgeBaseIds()) {
            String kbId = raw == null ? "" : raw.trim();
            if (!KB_ID.matcher(kbId).matches()) {
                throw PlatformException.invalid("knowledgeBaseIds contains an invalid id");
            }
            knowledgeBaseIds.add(kbId);
        }
        if (knowledgeBaseIds.size() > 16) {
            throw PlatformException.invalid(
                "knowledgeBaseIds must contain at most 16 unique ids");
        }
        if (input.knowledgeTopK() < 1 || input.knowledgeTopK() > 20) {
            throw PlatformException.invalid("knowledgeTopK must be between 1 and 20");
        }
        if (!Double.isFinite(input.knowledgeMinScore())
            || input.knowledgeMinScore() < 0.0 || input.knowledgeMinScore() > 1.0) {
            throw PlatformException.invalid("knowledgeMinScore must be between 0 and 1");
        }
        if (input.knowledgeMaxContextChars() < 256
            || input.knowledgeMaxContextChars() > 20_000) {
            throw PlatformException.invalid(
                "knowledgeMaxContextChars must be between 256 and 20000");
        }
        return new AgentDraftInput(
            name, description, prompt, modelRef, new ArrayList<>(sorted),
            new ArrayList<>(knowledgeBaseIds), input.knowledgeTopK(),
            input.knowledgeMinScore(), input.knowledgeMaxContextChars());
    }

    private static void requireRevision(long revision) {
        if (revision < 1) {
            throw PlatformException.invalid("revision must be positive");
        }
    }

    private static void requireAgentIdForLookup(String agentId) {
        if (agentId == null || !AGENT_ID.matcher(agentId).matches()) {
            throw PlatformException.notFound("Agent not found");
        }
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
