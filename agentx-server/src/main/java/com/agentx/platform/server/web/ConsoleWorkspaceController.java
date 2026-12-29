package com.agentx.platform.server.web;

import com.agentx.platform.core.agent.ReadOnlyToolCatalog;
import com.agentx.platform.core.model.ModelCatalog;
import com.agentx.platform.protocol.ConsoleModelOptionView;
import com.agentx.platform.protocol.ConsoleWorkspaceView;
import com.agentx.platform.protocol.ToolCatalogView;
import com.agentx.platform.server.console.ConsoleSessionService;
import com.agentx.platform.server.console.ConsoleSessionService.AdminSession;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Console workbench summary and read-only connector catalog. Only the
 * authenticated pilot administrator's tenant/workspace is used; no global
 * admin credential or cross-scope data is involved.
 */
@RestController
@RequestMapping("/console/api")
public class ConsoleWorkspaceController {

    private final ConsoleSessionService sessions;
    private final ReadOnlyToolCatalog toolCatalog;
    private final JdbcTemplate jdbc;
    private final Environment environment;
    private final Clock clock;
    private final List<String> modelOptions;
    private final List<ConsoleModelOptionView> modelDetails;

    public ConsoleWorkspaceController(
        ConsoleSessionService sessions,
        ReadOnlyToolCatalog toolCatalog,
        JdbcTemplate jdbc,
        Environment environment,
        Clock clock,
        ModelCatalog modelCatalog
    ) {
        this.sessions = sessions;
        this.toolCatalog = toolCatalog;
        this.jdbc = jdbc;
        this.environment = environment;
        this.clock = clock;
        this.modelOptions = modelCatalog.options().stream()
            .map(option -> option.ref())
            .toList();
        this.modelDetails = modelCatalog.options().stream()
            .map(option -> new ConsoleModelOptionView(
                option.ref(), option.displayName(), option.description()))
            .toList();
    }

    @GetMapping("/workspace")
    public ConsoleWorkspaceView workspace(HttpServletRequest httpRequest) {
        AdminSession session = sessions.requireAdmin(httpRequest, null, false);
        List<ReadOnlyToolCatalog.Entry> entries = toolCatalog.entries(
            session.tenantId(), session.workspaceId(), null);
        int httpRead = 0;
        int httpWrite = 0;
        int mcpRead = 0;
        int mcpWrite = 0;
        for (ReadOnlyToolCatalog.Entry entry : entries) {
            if ("mcp".equals(entry.source())) {
                if (entry.readOnly()) { mcpRead++; } else { mcpWrite++; }
            } else {
                if (entry.readOnly()) { httpRead++; } else { httpWrite++; }
            }
        }
        boolean databaseReachable;
        try {
            Integer value = jdbc.queryForObject("SELECT 1", Integer.class);
            databaseReachable = value != null && value == 1;
        } catch (RuntimeException unavailable) {
            databaseReachable = false;
        }
        return new ConsoleWorkspaceView(
            session.username(),
            session.tenantId(),
            session.workspaceId(),
            modelOptions,
            modelDetails,
            new ConsoleWorkspaceView.Connectors(
                environment.getProperty(
                    "agentx.connectors.http.enabled", Boolean.class, false),
                httpRead,
                httpWrite,
                environment.getProperty(
                    "agentx.connectors.mcp.enabled", Boolean.class, false),
                mcpRead,
                mcpWrite
            ),
            new ConsoleWorkspaceView.Health(databaseReachable, Instant.now(clock)),
            sessions.approvalEntryAvailable()
        );
    }

    @GetMapping("/connectors/catalog")
    public ToolCatalogView catalog(
        @RequestParam(name = "query", required = false) String query,
        HttpServletRequest httpRequest
    ) {
        AdminSession session = sessions.requireAdmin(httpRequest, null, false);
        List<ReadOnlyToolCatalog.Entry> entries = new ArrayList<>(toolCatalog.entries(
            session.tenantId(), session.workspaceId(), null));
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

    static List<String> parseList(String raw) {
        List<String> values = new ArrayList<>();
        if (raw != null) {
            for (String part : raw.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty() && !values.contains(trimmed)) {
                    values.add(trimmed);
                }
            }
        }
        if (values.isEmpty()) {
            values.add("default");
        }
        return List.copyOf(values);
    }
}
