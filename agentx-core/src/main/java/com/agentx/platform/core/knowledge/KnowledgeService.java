package com.agentx.platform.core.knowledge;

import com.agentx.platform.core.auth.RoleCatalog;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchIndex;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Application service for scoped knowledge-base governance. It enforces role
 * catalog validation, active-base restrictions, scoped 404s, SHA-256
 * idempotency and keyset pagination independently of HTTP.
 */
public final class KnowledgeService implements KnowledgeBindingValidator {

    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int MAX_PAGE_SIZE = 200;
    public static final int MAX_DOCUMENT_BYTES = 10 * 1024 * 1024;
    public static final int MAX_BINDINGS = 16;
    public static final int MAX_ROLES = 16;
    private static final int MAX_FILENAME = 255;
    private static final int MAX_MIME = 128;
    private static final int MAX_CHUNK_CONTENT = 100_000;
    private static final Pattern SAFE_ROLE =
        Pattern.compile("^[A-Za-z][A-Za-z0-9_.:-]{0,63}$");

    private final KnowledgeStore store;
    private final RoleCatalog roleCatalog;
    private final Clock clock;
    private final int maxDocumentBytes;
    private final KnowledgeSearchIndex searchIndex;

    public KnowledgeService(
        KnowledgeStore store,
        RoleCatalog roleCatalog,
        Clock clock
    ) {
        this(store, roleCatalog, clock, MAX_DOCUMENT_BYTES);
    }

    public KnowledgeService(
        KnowledgeStore store,
        RoleCatalog roleCatalog,
        Clock clock,
        int maxDocumentBytes
    ) {
        this(store, roleCatalog, clock, maxDocumentBytes, null);
    }

    public KnowledgeService(
        KnowledgeStore store,
        RoleCatalog roleCatalog,
        Clock clock,
        int maxDocumentBytes,
        KnowledgeSearchIndex searchIndex
    ) {
        this.store = Objects.requireNonNull(store, "store");
        this.roleCatalog = Objects.requireNonNull(roleCatalog, "roleCatalog");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (maxDocumentBytes < 1 || maxDocumentBytes > MAX_DOCUMENT_BYTES) {
            throw new IllegalArgumentException(
                "maxDocumentBytes must be between 1 and " + MAX_DOCUMENT_BYTES);
        }
        this.maxDocumentBytes = maxDocumentBytes;
        this.searchIndex = searchIndex;
    }

    public KnowledgeBase createBase(
        String tenantId,
        String workspaceId,
        String name,
        String description,
        KnowledgeChunkConfig chunkConfig,
        List<String> allowedRoles,
        String embeddingModel,
        String actor
    ) {
        requireScope(tenantId, workspaceId);
        requireActor(actor);
        List<String> roles = normalizedRoles(allowedRoles);
        roleCatalog.requireAllowed(roles);
        Instant now = clock.instant();
        KnowledgeBase base = new KnowledgeBase(
            tenantId, workspaceId, "kb_" + compactUuid(),
            name == null ? "" : name.strip(),
            description == null ? "" : description.strip(),
            KnowledgeBaseStatus.ACTIVE,
            chunkConfig == null ? KnowledgeChunkConfig.defaults() : chunkConfig,
            roles,
            embeddingModel,
            1,
            now, actor, now, actor);
        store.insertBase(base);
        return base;
    }

    public KnowledgeBase updateBase(
        String tenantId,
        String workspaceId,
        String kbId,
        String name,
        String description,
        KnowledgeChunkConfig chunkConfig,
        List<String> allowedRoles,
        String embeddingModel,
        String actor
    ) {
        return updateBase(tenantId, workspaceId, kbId, name, description,
            chunkConfig, allowedRoles, embeddingModel, actor, null);
    }

    public KnowledgeBase updateBase(
        String tenantId,
        String workspaceId,
        String kbId,
        String name,
        String description,
        KnowledgeChunkConfig chunkConfig,
        List<String> allowedRoles,
        String embeddingModel,
        String actor,
        Long expectedRevision
    ) {
        KnowledgeBase current = requireBase(tenantId, workspaceId, kbId);
        if (expectedRevision != null && current.revision() != expectedRevision) {
            throw conflict(
                "Knowledge base was updated by another request; reload and retry");
        }
        requireActor(actor);
        List<String> roles = normalizedRoles(allowedRoles);
        roleCatalog.requireAllowed(roles);
        Instant now = clock.instant();
        long baseRevision = expectedRevision != null ? expectedRevision : current.revision();
        KnowledgeBase changed = new KnowledgeBase(
            current.tenantId(), current.workspaceId(), current.kbId(),
            name == null ? "" : name.strip(),
            description == null ? "" : description.strip(),
            current.status(),
            chunkConfig == null ? KnowledgeChunkConfig.defaults() : chunkConfig,
            roles,
            embeddingModel,
            baseRevision + 1,
            current.createdAt(), current.createdBy(), now, actor);
        return store.updateBase(changed, baseRevision);
    }

    public List<String> validateSearchRoles(List<String> roles) {
        List<String> normalized = normalizedRoles(roles);
        if (normalized.size() > MAX_ROLES) {
            throw PlatformException.invalid(
                "At most " + MAX_ROLES + " roles may be specified");
        }
        roleCatalog.requireAllowed(normalized);
        return normalized;
    }

    public KnowledgeBase archive(
        String tenantId,
        String workspaceId,
        String kbId,
        String actor
    ) {
        return changeStatus(tenantId, workspaceId, kbId,
            KnowledgeBaseStatus.ARCHIVED, actor);
    }

    public KnowledgeBase restore(
        String tenantId,
        String workspaceId,
        String kbId,
        String actor
    ) {
        return changeStatus(tenantId, workspaceId, kbId,
            KnowledgeBaseStatus.ACTIVE, actor);
    }

    public KnowledgeBase requireBase(
        String tenantId,
        String workspaceId,
        String kbId
    ) {
        requireScope(tenantId, workspaceId);
        return store.findBase(tenantId, workspaceId, kbId)
            .orElseThrow(() -> PlatformException.notFound("Knowledge base not found"));
    }

    public KnowledgeBasePage listBases(
        String tenantId,
        String workspaceId,
        String cursor,
        Integer limit
    ) {
        requireScope(tenantId, workspaceId);
        int pageSize = pageSize(limit);
        KnowledgeBaseCursor after = cursor == null
            ? null : KnowledgeBaseCursor.decode(cursor);
        List<KnowledgeBase> rows = store.listBases(
            tenantId, workspaceId, after, pageSize + 1);
        boolean more = rows.size() > pageSize;
        List<KnowledgeBase> items = more
            ? List.copyOf(rows.subList(0, pageSize)) : List.copyOf(rows);
        String next = more
            ? KnowledgeBaseCursor.encode(items.get(items.size() - 1)) : null;
        return new KnowledgeBasePage(items, next);
    }

    public KnowledgeDocument uploadDocument(
        String tenantId,
        String workspaceId,
        String kbId,
        String filename,
        String mimeType,
        byte[] content
    ) {
        KnowledgeBase base = requireBase(tenantId, workspaceId, kbId);
        if (base.status() != KnowledgeBaseStatus.ACTIVE) {
            throw conflict("Knowledge base is archived");
        }
        String safeName = safeFilename(filename);
        String safeMime = safeMime(mimeType);
        if (content == null || content.length == 0) {
            throw PlatformException.invalid("Document content is required");
        }
        if (content.length > maxDocumentBytes) {
            throw PlatformException.invalid("Document exceeds the size limit");
        }
        String sha = KnowledgeText.sha256Hex(content);
        if (store.findDocumentBySha(tenantId, workspaceId, kbId, sha).isPresent()) {
            throw conflict("A document with the same content already exists in this knowledge base");
        }
        Instant now = clock.instant();
        KnowledgeDocument document = new KnowledgeDocument(
            "doc_" + compactUuid(),
            tenantId, workspaceId, kbId,
            safeName, safeMime, content.length, sha, content,
            DocumentStatus.PENDING, null, null, null, 0,
            now, now, null);
        store.insertDocument(document);
        return document;
    }

    public KnowledgeDocument retryDocument(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId
    ) {
        KnowledgeDocument document = requireDocument(
            tenantId, workspaceId, kbId, documentId);
        if (document.status() != DocumentStatus.FAILED) {
            throw conflict("Only a failed document can be retried");
        }
        Instant now = clock.instant();
        if (!store.resetDocumentForIngestion(
            tenantId, workspaceId, kbId, documentId, now)) {
            throw conflict("Document status changed; reload and retry");
        }
        return requireDocument(tenantId, workspaceId, kbId, documentId);
    }

    public KnowledgeDocument reindexDocument(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId
    ) {
        KnowledgeDocument document = requireDocument(
            tenantId, workspaceId, kbId, documentId);
        if (document.status() != DocumentStatus.READY
            && document.status() != DocumentStatus.FAILED) {
            throw conflict("Document is already being indexed");
        }
        Instant now = clock.instant();
        if (!store.resetDocumentForIngestion(
            tenantId, workspaceId, kbId, documentId, now)) {
            throw conflict("Document status changed; reload and retry");
        }
        return requireDocument(tenantId, workspaceId, kbId, documentId);
    }

    public KnowledgeDocument requireDocument(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId
    ) {
        requireBase(tenantId, workspaceId, kbId);
        return store.findDocument(tenantId, workspaceId, kbId, documentId)
            .orElseThrow(() -> PlatformException.notFound("Knowledge document not found"));
    }

    public KnowledgeDocumentPage listDocuments(
        String tenantId,
        String workspaceId,
        String kbId,
        String cursor,
        Integer limit
    ) {
        requireBase(tenantId, workspaceId, kbId);
        int pageSize = pageSize(limit);
        KnowledgeDocumentCursor after = cursor == null
            ? null : KnowledgeDocumentCursor.decode(cursor);
        List<KnowledgeDocument> rows = store.listDocuments(
            tenantId, workspaceId, kbId, after, pageSize + 1);
        boolean more = rows.size() > pageSize;
        List<KnowledgeDocument> items = more
            ? List.copyOf(rows.subList(0, pageSize)) : List.copyOf(rows);
        String next = more
            ? KnowledgeDocumentCursor.encode(items.get(items.size() - 1)) : null;
        return new KnowledgeDocumentPage(items, next);
    }

    public KnowledgeChunkPage listChunks(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        Boolean enabled,
        String cursor,
        Integer limit
    ) {
        requireDocument(tenantId, workspaceId, kbId, documentId);
        int pageSize = pageSize(limit);
        KnowledgeChunkCursor after = cursor == null
            ? null : KnowledgeChunkCursor.decode(cursor);
        List<KnowledgeChunk> rows = store.listChunks(
            tenantId, workspaceId, kbId, documentId, enabled, after, pageSize + 1);
        boolean more = rows.size() > pageSize;
        List<KnowledgeChunk> items = more
            ? List.copyOf(rows.subList(0, pageSize)) : List.copyOf(rows);
        String next = more
            ? KnowledgeChunkCursor.encode(items.get(items.size() - 1)) : null;
        return new KnowledgeChunkPage(items, next);
    }

    public KnowledgeChunk setChunkEnabled(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId,
        boolean enabled
    ) {
        requireDocument(tenantId, workspaceId, kbId, documentId);
        Instant now = clock.instant();
        KnowledgeChunk updated = store.updateChunkEnabled(
                tenantId, workspaceId, kbId, documentId, chunkId,
                enabled, now)
            .orElseThrow(() -> PlatformException.notFound("Knowledge chunk not found"));
        if (searchIndex != null) {
            searchIndex.updateChunkEnabled(
                tenantId, workspaceId, kbId, documentId, chunkId, enabled, now);
        }
        return updated;
    }

    public KnowledgeChunk requireChunk(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId
    ) {
        requireDocument(tenantId, workspaceId, kbId, documentId);
        return store.findChunk(
                tenantId, workspaceId, kbId, documentId, chunkId)
            .orElseThrow(() -> PlatformException.notFound("Knowledge chunk not found"));
    }

    public KnowledgeChunk updateChunkContent(
        String tenantId,
        String workspaceId,
        String kbId,
        String documentId,
        String chunkId,
        String content
    ) {
        requireDocument(tenantId, workspaceId, kbId, documentId);
        if (content == null || content.isBlank() || content.length() > MAX_CHUNK_CONTENT) {
            throw PlatformException.invalid(
                "Chunk content must be between 1 and " + MAX_CHUNK_CONTENT + " characters");
        }
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n');
        KnowledgeChunk updated = store.updateChunkContent(
                tenantId, workspaceId, kbId, documentId, chunkId,
                normalized, KnowledgeText.sha256Hex(normalized),
                KnowledgeText.estimateTokens(normalized), clock.instant())
            .orElseThrow(() -> PlatformException.notFound("Knowledge chunk not found"));
        if (searchIndex != null) {
            searchIndex.deleteChunkIndex(
                tenantId, workspaceId, kbId, documentId, chunkId);
        }
        return updated;
    }

    /**
     * Validates knowledge-base bindings for Agent publishing. Missing,
     * cross-scope, duplicate and archived ids fail with a safe 400 response.
     */
    @Override
    public List<String> requireBindable(
        String tenantId,
        String workspaceId,
        List<String> kbIds
    ) {
        requireScope(tenantId, workspaceId);
        Set<String> normalized = normalizedKbIds(kbIds);
        for (String kbId : normalized) {
            KnowledgeBase base = store.findBase(tenantId, workspaceId, kbId)
                .orElseThrow(() -> PlatformException.invalid(
                    "Knowledge base is not available for binding"));
            if (base.status() != KnowledgeBaseStatus.ACTIVE) {
                throw PlatformException.invalid(
                    "Knowledge base is not active for binding");
            }
        }
        return List.copyOf(normalized);
    }

    @Override
    public List<String> requireAssignable(
        String tenantId,
        String workspaceId,
        List<String> kbIds
    ) {
        requireScope(tenantId, workspaceId);
        Set<String> normalized = normalizedKbIds(kbIds);
        for (String kbId : normalized) {
            KnowledgeBase base = store.findBase(tenantId, workspaceId, kbId)
                .orElseThrow(() -> PlatformException.invalid(
                    "Knowledge base is not available for binding"));
            if (base.status() != KnowledgeBaseStatus.ACTIVE) {
                throw conflict("Knowledge base is archived");
            }
        }
        return List.copyOf(normalized);
    }

    public static Set<String> normalizedKbIds(List<String> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return Set.of();
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String kbId : kbIds) {
            if (kbId == null || kbId.isBlank() || kbId.length() > 80) {
                throw PlatformException.invalid("knowledgeBaseIds contains an invalid id");
            }
            normalized.add(kbId);
        }
        if (normalized.size() > MAX_BINDINGS) {
            throw PlatformException.invalid(
                "At most " + MAX_BINDINGS + " knowledge bases can be bound");
        }
        return normalized.stream().sorted().collect(
            java.util.stream.Collectors.toCollection(LinkedHashSet::new));
    }

    private KnowledgeBase changeStatus(
        String tenantId,
        String workspaceId,
        String kbId,
        KnowledgeBaseStatus target,
        String actor
    ) {
        KnowledgeBase current = requireBase(tenantId, workspaceId, kbId);
        requireActor(actor);
        if (current.status() == target) {
            return current;
        }
        Instant now = clock.instant();
        KnowledgeBase changed = new KnowledgeBase(
            current.tenantId(), current.workspaceId(), current.kbId(),
            current.name(), current.description(), target,
            current.chunkConfig(), current.allowedRoles(),
            current.embeddingModel(), current.revision() + 1,
            current.createdAt(), current.createdBy(), now, actor);
        return store.updateBase(changed, current.revision());
    }

    private List<String> normalizedRoles(List<String> allowedRoles) {
        if (allowedRoles == null) {
            return List.of();
        }
        ArrayList<String> sorted = new ArrayList<>();
        for (String role : allowedRoles) {
            if (role == null || role.isBlank()) {
                throw PlatformException.invalid("allowedRoles must not contain blanks");
            }
            String normalized = role.strip();
            if (!SAFE_ROLE.matcher(normalized).matches()) {
                throw PlatformException.invalid("allowedRoles contains an invalid role");
            }
            sorted.add(normalized);
        }
        sorted.sort(String::compareTo);
        return List.copyOf(new LinkedHashSet<>(sorted));
    }

    private static String safeFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            throw PlatformException.invalid("filename is required");
        }
        String normalized = filename.replace('\\', '/');
        String base = normalized.substring(normalized.lastIndexOf('/') + 1).strip();
        if (base.isEmpty() || base.length() > MAX_FILENAME
            || base.equals(".") || base.equals("..")
            || base.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f)) {
            throw PlatformException.invalid("filename is invalid");
        }
        return base;
    }

    private static String safeMime(String mimeType) {
        String value = mimeType == null ? "" : mimeType.strip().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            return "application/octet-stream";
        }
        if (value.length() > MAX_MIME
            || !value.matches("^[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+$")) {
            throw PlatformException.invalid("mimeType is invalid");
        }
        return value;
    }

    private static int pageSize(Integer limit) {
        if (limit == null) {
            return DEFAULT_PAGE_SIZE;
        }
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw PlatformException.invalid(
                "limit must be between 1 and " + MAX_PAGE_SIZE);
        }
        return limit;
    }

    private static void requireScope(String tenantId, String workspaceId) {
        if (tenantId == null || tenantId.isBlank()
            || workspaceId == null || workspaceId.isBlank()) {
            throw PlatformException.invalid("tenant and workspace are required");
        }
    }

    private static void requireActor(String actor) {
        if (actor == null || actor.isBlank()) {
            throw PlatformException.invalid("actor is required");
        }
    }

    private static String compactUuid() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static PlatformException conflict(String message) {
        return new PlatformException(PlatformException.Code.CONFLICT, message);
    }
}
