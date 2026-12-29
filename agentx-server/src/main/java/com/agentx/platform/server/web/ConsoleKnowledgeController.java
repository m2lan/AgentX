package com.agentx.platform.server.web;

import com.agentx.platform.core.console.AdminAuditActions;
import com.agentx.platform.core.console.AdminAuditService;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.knowledge.DocumentStatus;
import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeBasePage;
import com.agentx.platform.core.knowledge.KnowledgeChunk;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.core.knowledge.KnowledgeChunkPage;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.KnowledgeDocumentPage;
import com.agentx.platform.core.knowledge.KnowledgeService;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchHit;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchOptions;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchResult;
import com.agentx.platform.core.knowledge.search.KnowledgeSearchScope;
import com.agentx.platform.core.model.EmbeddingClient;
import com.agentx.platform.knowledge.search.KnowledgeHybridSearcher;
import com.agentx.platform.knowledge.search.KnowledgeIndexer;
import com.agentx.platform.protocol.KnowledgeBasePageView;
import com.agentx.platform.protocol.KnowledgeBaseRequest;
import com.agentx.platform.protocol.KnowledgeBaseView;
import com.agentx.platform.protocol.KnowledgeChunkPageView;
import com.agentx.platform.protocol.KnowledgeChunkUpdateRequest;
import com.agentx.platform.protocol.KnowledgeChunkView;
import com.agentx.platform.protocol.KnowledgeDocumentPageView;
import com.agentx.platform.protocol.KnowledgeDocumentView;
import com.agentx.platform.protocol.KnowledgeSearchHitView;
import com.agentx.platform.protocol.KnowledgeSearchTestRequest;
import com.agentx.platform.protocol.KnowledgeSearchTestView;
import com.agentx.platform.server.console.ConsoleSessionService;
import com.agentx.platform.server.console.ConsoleSessionService.AdminSession;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Console knowledge governance API. Scope and actor come only from the
 * authenticated console session; uploads are bounded, and audit records carry
 * fixed actions and ids only (never document or chunk text).
 */
@RestController
@RequestMapping("/console/api/knowledge-bases")
@ConditionalOnProperty(prefix = "agentx.knowledge", name = "enabled", havingValue = "true")
public class ConsoleKnowledgeController {

    private final ConsoleSessionService sessions;
    private final KnowledgeService knowledge;
    private final KnowledgeHybridSearcher searcher;
    private final KnowledgeIndexer indexer;
    private final EmbeddingClient embeddings;
    private final AdminAuditService audit;
    private final Clock clock;

    public ConsoleKnowledgeController(
        ConsoleSessionService sessions,
        KnowledgeService knowledge,
        KnowledgeHybridSearcher searcher,
        KnowledgeIndexer indexer,
        EmbeddingClient embeddings,
        AdminAuditService audit,
        Clock clock
    ) {
        this.sessions = sessions;
        this.knowledge = knowledge;
        this.searcher = searcher;
        this.indexer = indexer;
        this.embeddings = embeddings;
        this.audit = audit;
        this.clock = clock;
    }

    @GetMapping
    public KnowledgeBasePageView list(
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAdmin(request, null, false);
        KnowledgeBasePage page = knowledge.listBases(
            session.tenantId(), session.workspaceId(), cursor, limit);
        return new KnowledgeBasePageView(
            page.items().stream().map(ConsoleKnowledgeController::baseView).toList(),
            page.nextCursor());
    }

    @PostMapping
    public ResponseEntity<KnowledgeBaseView> create(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody KnowledgeBaseRequest body,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAgentWrite(request, csrf, true);
        KnowledgeBase base = knowledge.createBase(
            session.tenantId(), session.workspaceId(),
            body.name(), body.description(),
            chunkConfig(body, null), body.allowedRoles(),
            embeddings.model(), session.username());
        recordAudit(session, AdminAuditActions.KB_CREATE, base.kbId());
        return ResponseEntity.status(HttpStatus.CREATED).body(baseView(base));
    }

    @GetMapping("/{kbId}")
    public KnowledgeBaseView detail(
        @PathVariable String kbId,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAdmin(request, null, false);
        return baseView(knowledge.requireBase(
            session.tenantId(), session.workspaceId(), kbId));
    }

    @PutMapping("/{kbId}")
    public KnowledgeBaseView update(
        @PathVariable String kbId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody KnowledgeBaseRequest body,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAgentWrite(request, csrf, true);
        KnowledgeBase current = knowledge.requireBase(
            session.tenantId(), session.workspaceId(), kbId);
        KnowledgeBase updated = knowledge.updateBase(
            session.tenantId(), session.workspaceId(), kbId,
            body.name() == null ? current.name() : body.name(),
            body.description() == null ? current.description() : body.description(),
            chunkConfig(body, current),
            body.allowedRoles() == null ? current.allowedRoles() : body.allowedRoles(),
            embeddings.model(), session.username(), body.expectedRevision());
        recordAudit(session, AdminAuditActions.KB_UPDATE, kbId);
        return baseView(updated);
    }

    @PostMapping("/{kbId}/archive")
    public KnowledgeBaseView archive(
        @PathVariable String kbId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAgentWrite(request, csrf, true);
        KnowledgeBase archived = knowledge.archive(
            session.tenantId(), session.workspaceId(), kbId, session.username());
        recordAudit(session, AdminAuditActions.KB_ARCHIVE, kbId);
        return baseView(archived);
    }

    @PostMapping("/{kbId}/restore")
    public KnowledgeBaseView restore(
        @PathVariable String kbId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAgentWrite(request, csrf, true);
        KnowledgeBase restored = knowledge.restore(
            session.tenantId(), session.workspaceId(), kbId, session.username());
        recordAudit(session, AdminAuditActions.KB_RESTORE, kbId);
        return baseView(restored);
    }

    @GetMapping("/{kbId}/documents")
    public KnowledgeDocumentPageView documents(
        @PathVariable String kbId,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAdmin(request, null, false);
        KnowledgeDocumentPage page = knowledge.listDocuments(
            session.tenantId(), session.workspaceId(), kbId, cursor, limit);
        return new KnowledgeDocumentPageView(
            page.items().stream().map(ConsoleKnowledgeController::documentView).toList(),
            page.nextCursor());
    }

    @PostMapping("/{kbId}/documents")
    public ResponseEntity<KnowledgeDocumentView> upload(
        @PathVariable String kbId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestPart("file") MultipartFile file,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAgentWrite(request, csrf, true);
        if (file == null || file.isEmpty()) {
            throw PlatformException.invalid("Document content is required");
        }
        try {
            KnowledgeDocument document = knowledge.uploadDocument(
                session.tenantId(), session.workspaceId(), kbId,
                file.getOriginalFilename(), file.getContentType(), file.getBytes());
            recordAudit(session, AdminAuditActions.KB_DOC_UPLOAD, document.documentId());
            return ResponseEntity.status(HttpStatus.CREATED).body(documentView(document));
        } catch (IOException unreadable) {
            throw PlatformException.invalid("Unable to read the uploaded document");
        }
    }

    @PostMapping("/{kbId}/documents/{documentId}/retry")
    public KnowledgeDocumentView retry(
        @PathVariable String kbId,
        @PathVariable String documentId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAgentWrite(request, csrf, true);
        KnowledgeDocument retried = knowledge.retryDocument(
            session.tenantId(), session.workspaceId(), kbId, documentId);
        recordAudit(session, AdminAuditActions.KB_DOC_REINDEX, documentId);
        return documentView(retried);
    }

    @PostMapping("/{kbId}/documents/{documentId}/reindex")
    public KnowledgeDocumentView reindex(
        @PathVariable String kbId,
        @PathVariable String documentId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAgentWrite(request, csrf, true);
        KnowledgeDocument reindexed = knowledge.reindexDocument(
            session.tenantId(), session.workspaceId(), kbId, documentId);
        recordAudit(session, AdminAuditActions.KB_DOC_REINDEX, documentId);
        return documentView(reindexed);
    }

    @GetMapping("/{kbId}/documents/{documentId}/chunks")
    public KnowledgeChunkPageView chunks(
        @PathVariable String kbId,
        @PathVariable String documentId,
        @RequestParam(name = "enabled", required = false) Boolean enabled,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAdmin(request, null, false);
        KnowledgeChunkPage page = knowledge.listChunks(
            session.tenantId(), session.workspaceId(), kbId, documentId,
            enabled, cursor, limit);
        return new KnowledgeChunkPageView(
            page.items().stream().map(ConsoleKnowledgeController::chunkView).toList(),
            page.nextCursor());
    }

    @PutMapping("/{kbId}/documents/{documentId}/chunks/{chunkId}")
    public KnowledgeChunkView updateChunk(
        @PathVariable String kbId,
        @PathVariable String documentId,
        @PathVariable String chunkId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody KnowledgeChunkUpdateRequest body,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAgentWrite(request, csrf, true);
        knowledge.requireChunk(
            session.tenantId(), session.workspaceId(), kbId, documentId, chunkId);
        if (body.content() != null) {
            knowledge.updateChunkContent(
                session.tenantId(), session.workspaceId(), kbId, documentId,
                chunkId, body.content());
        }
        if (body.enabled() != null) {
            knowledge.setChunkEnabled(
                session.tenantId(), session.workspaceId(), kbId, documentId,
                chunkId, body.enabled());
        }
        KnowledgeChunk updated = knowledge.requireChunk(
            session.tenantId(), session.workspaceId(), kbId, documentId, chunkId);
        indexer.reindexChunk(updated, clock.instant());
        recordAudit(session, AdminAuditActions.KB_CHUNK_UPDATE, chunkId);
        return chunkView(updated);
    }

    @PostMapping("/{kbId}/documents/{documentId}/chunks/{chunkId}/reindex")
    public KnowledgeChunkView reindexChunk(
        @PathVariable String kbId,
        @PathVariable String documentId,
        @PathVariable String chunkId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAgentWrite(request, csrf, true);
        KnowledgeChunk chunk = knowledge.requireChunk(
            session.tenantId(), session.workspaceId(), kbId, documentId, chunkId);
        indexer.reindexChunk(chunk, clock.instant());
        recordAudit(session, AdminAuditActions.KB_CHUNK_UPDATE, chunkId);
        return chunkView(chunk);
    }

    /**
     * Read-only retrieval bench. It writes no Run history or model context.
     */
    @PostMapping("/{kbId}/search-test")
    public KnowledgeSearchTestView searchTest(
        @PathVariable String kbId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody KnowledgeSearchTestRequest body,
        HttpServletRequest request
    ) {
        AdminSession session = sessions.requireAdmin(request, csrf, true);
        knowledge.requireBase(session.tenantId(), session.workspaceId(), kbId);
        KnowledgeSearchOptions defaults = KnowledgeSearchOptions.defaults();
        try {
            KnowledgeSearchOptions options = new KnowledgeSearchOptions(
                body.topK() == null ? defaults.topK() : body.topK(),
                body.minScore() == null ? defaults.minScore() : body.minScore(),
                body.maxContextChars() == null
                    ? defaults.maxContextChars() : body.maxContextChars(),
                defaults.rrfK(), defaults.maxCandidates(), defaults.maxRerankCandidates());
            Set<String> roles = body.roles() == null || body.roles().isEmpty()
                ? new LinkedHashSet<>(session.roles())
                : new LinkedHashSet<>(knowledge.validateSearchRoles(body.roles()));
            KnowledgeSearchResult result = searcher.search(
                new KnowledgeSearchScope(
                    session.tenantId(), session.workspaceId(), roles, Set.of(kbId)),
                body.query(), options);
            return new KnowledgeSearchTestView(
                result.hits().stream()
                    .map(ConsoleKnowledgeController::searchHitView).toList(),
                result.contextChars());
        } catch (IllegalArgumentException invalid) {
            throw PlatformException.invalid(invalid.getMessage() == null
                ? "Search parameters are invalid" : invalid.getMessage());
        }
    }

    private KnowledgeChunkConfig chunkConfig(
        KnowledgeBaseRequest body,
        KnowledgeBase current
    ) {
        KnowledgeChunkConfig fallback = current == null
            ? KnowledgeChunkConfig.defaults() : current.chunkConfig();
        try {
            return new KnowledgeChunkConfig(
                body.maxParentChars() == null
                    ? fallback.maxParentChars() : body.maxParentChars(),
                body.maxChildChars() == null
                    ? fallback.maxChildChars() : body.maxChildChars(),
                body.overlapChars() == null
                    ? fallback.overlapChars() : body.overlapChars());
        } catch (IllegalArgumentException invalid) {
            throw PlatformException.invalid("Chunk configuration is invalid");
        }
    }

    private void recordAudit(AdminSession session, String action, String targetId) {
        audit.record(
            session.username(), session.tenantId(), session.workspaceId(),
            session.roles(), action, "knowledge", targetId, "success");
    }

    private static KnowledgeBaseView baseView(KnowledgeBase base) {
        return new KnowledgeBaseView(
            base.kbId(), base.name(), base.description(), base.status().name(),
            base.chunkConfig().maxParentChars(), base.chunkConfig().maxChildChars(),
            base.chunkConfig().overlapChars(), base.allowedRoles(),
            base.embeddingModel(), base.revision(), base.createdAt(), base.createdBy(),
            base.updatedAt(), base.updatedBy());
    }

    private static KnowledgeDocumentView documentView(KnowledgeDocument document) {
        return new KnowledgeDocumentView(
            document.documentId(), document.kbId(), document.filename(),
            document.mimeType(), document.sizeBytes(), document.contentSha256(),
            document.status().name(), document.errorCode(), document.attemptCount(),
            document.createdAt(), document.updatedAt(), document.indexedAt());
    }

    private static KnowledgeChunkView chunkView(KnowledgeChunk chunk) {
        return new KnowledgeChunkView(
            chunk.chunkId(), chunk.documentId(), chunk.parentChunkId(),
            chunk.chunkIndex(), chunk.headingPath(), chunk.locator(),
            chunk.content(), chunk.tokenEstimate(), chunk.enabled(),
            chunk.contentSha256(), chunk.createdAt(), chunk.updatedAt());
    }

    private static KnowledgeSearchHitView searchHitView(KnowledgeSearchHit hit) {
        return new KnowledgeSearchHitView(
            hit.documentId(), hit.documentName(), hit.chunkId(), hit.parentChunkId(),
            hit.headingPath(), hit.locator(), hit.bm25Score(), hit.vectorScore(),
            hit.rrfScore(), hit.rerankScore(), hit.excerpt(), hit.context());
    }
}
