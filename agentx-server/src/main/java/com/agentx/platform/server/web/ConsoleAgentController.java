package com.agentx.platform.server.web;

import com.agentx.platform.core.agent.AgentDetail;
import com.agentx.platform.core.agent.AgentDraft;
import com.agentx.platform.core.agent.AgentDraftInput;
import com.agentx.platform.core.agent.AgentPage;
import com.agentx.platform.core.agent.AgentRecord;
import com.agentx.platform.core.agent.AgentService;
import com.agentx.platform.core.agent.AgentVersion;
import com.agentx.platform.core.agent.ReadOnlyToolCatalog;
import com.agentx.platform.core.console.AdminAuditActions;
import com.agentx.platform.core.console.AdminAuditService;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.AgentDraftView;
import com.agentx.platform.protocol.AgentPageView;
import com.agentx.platform.protocol.AgentSummaryView;
import com.agentx.platform.protocol.AgentVersionListView;
import com.agentx.platform.protocol.AgentVersionView;
import com.agentx.platform.protocol.AgentView;
import com.agentx.platform.protocol.ConsoleEmbedTokenView;
import com.agentx.platform.protocol.CreateAgentRequest;
import com.agentx.platform.protocol.PublishAgentRequest;
import com.agentx.platform.protocol.RestoreAgentVersionRequest;
import com.agentx.platform.protocol.ToolCatalogView;
import com.agentx.platform.protocol.UpdateAgentDraftRequest;
import com.agentx.platform.server.console.ConsoleSessionService;
import com.agentx.platform.server.console.ConsoleSessionService.AdminSession;
import com.agentx.platform.server.console.ConsoleSessionService.IssuedDebugToken;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Scoped agent management routes for the pilot console session. The tenant
 * and workspace always come from the server-side session, never from the body
 * or path; every write requires the per-session CSRF token.
 */
@RestController
@RequestMapping("/console/api/agents")
public class ConsoleAgentController {

    private final ConsoleSessionService sessions;
    private final AgentService agents;
    private final ReadOnlyToolCatalog toolCatalog;
    private final AdminAuditService audit;

    public ConsoleAgentController(
        ConsoleSessionService sessions,
        AgentService agents,
        ReadOnlyToolCatalog toolCatalog,
        AdminAuditService audit
    ) {
        this.sessions = sessions;
        this.agents = agents;
        this.toolCatalog = toolCatalog;
        this.audit = audit;
    }

    @GetMapping
    public AgentPageView list(
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAdmin(httpRequest, null, false);
        AgentPage page = agents.list(
            session.tenantId(), session.workspaceId(), limit, cursor);
        return new AgentPageView(
            page.items().stream().map(ConsoleAgentController::summary).toList(),
            page.nextCursor()
        );
    }

    @PostMapping
    public ResponseEntity<AgentView> create(
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody CreateAgentRequest request,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAgentWrite(httpRequest, csrf, true);
        AgentDetail detail = agents.create(
            session.tenantId(),
            session.workspaceId(),
            request.agentId(),
            session.username(),
            new AgentDraftInput(
                request.name(),
                request.description(),
                request.systemPrompt(),
                request.modelRef(),
                request.tools(),
                request.knowledgeBaseIds() == null
                    ? List.of() : request.knowledgeBaseIds(),
                request.knowledgeTopK() == null ? 5 : request.knowledgeTopK(),
                request.knowledgeMinScore() == null ? 0.0 : request.knowledgeMinScore(),
                request.knowledgeMaxContextChars() == null
                    ? 4_000 : request.knowledgeMaxContextChars()
            )
        );
        recordAudit(session, AdminAuditActions.AGENT_CREATE, detail.record().agentId());
        return ResponseEntity.status(HttpStatus.CREATED).body(view(detail));
    }

    @GetMapping("/{agentId}")
    public AgentView detail(
        @PathVariable String agentId,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAdmin(httpRequest, null, false);
        return view(agents.detail(session.tenantId(), session.workspaceId(), agentId));
    }

    @PutMapping("/{agentId}/draft")
    public AgentView updateDraft(
        @PathVariable String agentId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody UpdateAgentDraftRequest request,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAgentWrite(httpRequest, csrf, true);
        long revision = requireRevision(request.revision());
        AgentDetail current = agents.detail(
            session.tenantId(), session.workspaceId(), agentId);
        AgentDetail detail = agents.updateDraft(
            session.tenantId(),
            session.workspaceId(),
            agentId,
            revision,
            session.username(),
            new AgentDraftInput(
                request.name(),
                request.description(),
                request.systemPrompt(),
                request.modelRef(),
                request.tools(),
                request.knowledgeBaseIds() == null
                    ? current.record().draft().knowledgeBaseIds()
                    : request.knowledgeBaseIds(),
                request.knowledgeTopK() == null
                    ? current.record().draft().knowledgeTopK()
                    : request.knowledgeTopK(),
                request.knowledgeMinScore() == null
                    ? current.record().draft().knowledgeMinScore()
                    : request.knowledgeMinScore(),
                request.knowledgeMaxContextChars() == null
                    ? current.record().draft().knowledgeMaxContextChars()
                    : request.knowledgeMaxContextChars()
            )
        );
        recordAudit(session, AdminAuditActions.AGENT_UPDATE_DRAFT, agentId);
        return view(detail);
    }

    @PostMapping("/{agentId}/publish")
    public AgentVersionView publish(
        @PathVariable String agentId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody PublishAgentRequest request,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAgentWrite(httpRequest, csrf, true);
        AgentVersion version = agents.publish(
            session.tenantId(),
            session.workspaceId(),
            agentId,
            requireRevision(request.revision()),
            session.username()
        );
        recordAudit(session, AdminAuditActions.AGENT_PUBLISH, agentId);
        return version(version);
    }

    @GetMapping("/{agentId}/versions")
    public AgentVersionListView versions(
        @PathVariable String agentId,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAdmin(httpRequest, null, false);
        return new AgentVersionListView(
            agents.versions(session.tenantId(), session.workspaceId(), agentId)
                .stream()
                .map(ConsoleAgentController::version)
                .toList()
        );
    }

    @PostMapping("/{agentId}/versions/{version}/restore-draft")
    public AgentView restoreDraft(
        @PathVariable String agentId,
        @PathVariable long version,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        @RequestBody RestoreAgentVersionRequest request,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAgentWrite(httpRequest, csrf, true);
        AgentDetail detail = agents.restoreVersionToDraft(
            session.tenantId(),
            session.workspaceId(),
            agentId,
            version,
            requireRevision(request.revision()),
            session.username()
        );
        recordAudit(session, AdminAuditActions.AGENT_RESTORE_VERSION, agentId);
        return view(detail);
    }

    @PostMapping("/{agentId}/debug-token")
    public ConsoleEmbedTokenView debugToken(
        @PathVariable String agentId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAgentWrite(httpRequest, csrf, true);
        AgentDetail detail = agents.detail(session.tenantId(), session.workspaceId(), agentId);
        if (detail.published() == null) {
            throw new PlatformException(
                PlatformException.Code.CONFLICT, "Agent is not published");
        }
        IssuedDebugToken issued = sessions.issueDebugToken(session, agentId);
        return new ConsoleEmbedTokenView(
            issued.token(), issued.expiresAt(), issued.externalUserId());
    }

    @PostMapping("/{agentId}/archive")
    public AgentView archive(
        @PathVariable String agentId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAgentWrite(httpRequest, csrf, true);
        AgentDetail detail = agents.archive(
            session.tenantId(), session.workspaceId(), agentId, session.username());
        recordAudit(session, AdminAuditActions.AGENT_ARCHIVE, agentId);
        return view(detail);
    }

    @PostMapping("/{agentId}/restore")
    public AgentView restore(
        @PathVariable String agentId,
        @RequestHeader(name = ConsoleSessionService.CSRF_HEADER, required = false) String csrf,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAgentWrite(httpRequest, csrf, true);
        AgentDetail detail = agents.restore(
            session.tenantId(), session.workspaceId(), agentId, session.username());
        recordAudit(session, AdminAuditActions.AGENT_RESTORE, agentId);
        return view(detail);
    }

    @GetMapping("/{agentId}/tools")
    public ToolCatalogView tools(
        @PathVariable String agentId,
        @RequestParam(name = "query", required = false) String query,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAdmin(httpRequest, null, false);
        agents.detail(session.tenantId(), session.workspaceId(), agentId);
        List<ReadOnlyToolCatalog.Entry> entries = new ArrayList<>(toolCatalog.entries(
            session.tenantId(), session.workspaceId(), agentId));
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (!needle.isEmpty()) {
            entries.removeIf(entry ->
                entry.name() == null || !entry.name().toLowerCase(Locale.ROOT).contains(needle));
        }
        entries.sort(Comparator.comparing(
            entry -> entry.name() == null ? "" : entry.name().toLowerCase(Locale.ROOT)));
        return new ToolCatalogView(entries.stream()
            .map(entry -> new ToolCatalogView.Item(
                entry.name(), entry.source(), entry.readOnly(), entry.readOnly()))
            .toList());
    }

    private static long requireRevision(Long revision) {
        if (revision == null || revision < 1) {
            throw PlatformException.invalid("revision is required and must be positive");
        }
        return revision;
    }

    private void recordAudit(AdminSession session, String action, String targetId) {
        audit.record(
            session.username(), session.tenantId(), session.workspaceId(),
            session.roles(), action, "agent", targetId, "success");
    }

    private static AgentView view(AgentDetail detail) {
        AgentRecord record = detail.record();
        return new AgentView(
            record.agentId(),
            draftView(record.draft()),
            detail.published() == null ? null : version(detail.published()),
            record.latestVersion(),
            record.publishedVersion(),
            record.hasUnpublishedChanges(),
            record.createdAt(),
            record.createdBy(),
            record.status().name().toLowerCase(Locale.ROOT)
        );
    }

    private static AgentDraftView draftView(AgentDraft draft) {
        return new AgentDraftView(
            draft.name(),
            draft.description(),
            draft.systemPrompt(),
            draft.modelRef(),
            draft.tools(),
            draft.revision(),
            draft.updatedAt(),
            draft.updatedBy(),
            draft.knowledgeBaseIds(),
            draft.knowledgeTopK(),
            draft.knowledgeMinScore(),
            draft.knowledgeMaxContextChars()
        );
    }

    private static AgentVersionView version(AgentVersion version) {
        return new AgentVersionView(
            version.version(),
            version.sourceRevision(),
            version.name(),
            version.description(),
            version.systemPrompt(),
            version.modelRef(),
            version.tools(),
            version.publishedAt(),
            version.publishedBy(),
            version.knowledgeBaseIds(),
            version.knowledgeTopK(),
            version.knowledgeMinScore(),
            version.knowledgeMaxContextChars()
        );
    }

    private static AgentSummaryView summary(AgentRecord record) {
        return new AgentSummaryView(
            record.agentId(),
            record.draft().name(),
            record.draft().description(),
            record.draft().revision(),
            record.latestVersion(),
            record.publishedVersion(),
            record.hasUnpublishedChanges(),
            record.createdAt(),
            record.draft().updatedAt(),
            record.draft().updatedBy(),
            record.status().name().toLowerCase(Locale.ROOT)
        );
    }
}
