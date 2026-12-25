package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEventTypes;
import com.agentx.platform.server.web.AuditController;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolCallAuditApiTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "audit", "api", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "audit", "api", "test", "admin", "key", "0123456789", "abcdef");
    private static ConfigurableApplicationContext context;
    private static int port;
    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeAll
    static void startPlatform() {
        context = new SpringApplicationBuilder(AgentxPlatformApplication.class).run(
            "--server.port=0",
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.runtime=echo",
            "--agentx.worker.enabled=false",
            "--spring.datasource.url=jdbc:h2:mem:tool_audit_api_test;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "--spring.datasource.username=sa",
            "--spring.datasource.password="
        );
        port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }

    @AfterAll
    static void stopPlatform() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void auditorRoleReadsScopedToolMetadataWithLimitAndWithoutContent() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String aliceToken = tokens.issue(
            "tenant-audit", "workspace-1", "alice", "agent-1", 120).value();
        Principal alice = tokens.verify(aliceToken);
        String auditorToken = tokens.issue(
            "tenant-audit", "workspace-1", "auditor-1", "agent-1", 120,
            List.of("auditor")).value();
        String otherTenantAuditor = tokens.issue(
            "tenant-other", "workspace-1", "auditor-2", "agent-1", 120,
            List.of("auditor")).value();

        SessionService sessions = context.getBean(SessionService.class);
        RunService runService = context.getBean(RunService.class);
        RunStore runStore = context.getBean(RunStore.class);
        String sessionId = sessions.create(alice, "audit API", null).sessionId();
        AgentRun queued = runService.start(alice, sessionId, "lookup", "audit-api").run();
        runService.claimForExecution(
            queued.runId(), "audit-worker", Instant.now().plusSeconds(60));
        runStore.appendToolEvent(queued.runId(), "audit-worker",
            RunEventTypes.TOOL_CALL_STARTED, "call_1", "lookup_customer", null, Instant.now());
        runStore.appendToolEvent(queued.runId(), "audit-worker",
            RunEventTypes.TOOL_CALL_COMPLETED, "call_1", "lookup_customer", null, Instant.now());

        HttpResponse<String> response = send("/v1/audit/tool-calls", auditorToken);
        assertEquals(200, response.statusCode(), response.body());
        assertTrue(response.body().contains(queued.runId()), response.body());
        assertTrue(response.body().contains("\"toolName\":\"lookup_customer\""), response.body());
        assertTrue(response.body().contains("\"toolCallId\":\"call_1\""), response.body());
        assertTrue(response.body().contains("\"externalUserId\":\"alice\""), response.body());
        assertTrue(response.body().contains("\"eventType\":\"tool.call.started\""), response.body());
        assertFalse(response.body().contains("arguments"), response.body());

        HttpResponse<String> limited = send("/v1/audit/tool-calls?limit=1", auditorToken);
        assertEquals(200, limited.statusCode(), limited.body());
        assertEquals(1, limited.body().split("\"runId\"").length - 1, limited.body());
        assertEquals(403, send("/v1/audit/tool-calls", aliceToken).statusCode());
        assertEquals(400, send("/v1/audit/tool-calls?limit=0", auditorToken).statusCode());
        assertEquals(400, send("/v1/audit/tool-calls?limit=501", auditorToken).statusCode());
        HttpResponse<String> otherScope = send("/v1/audit/tool-calls", otherTenantAuditor);
        assertEquals(200, otherScope.statusCode(), otherScope.body());
        assertFalse(otherScope.body().contains(queued.runId()), otherScope.body());
    }

    @Test
    void filtersNarrowTheTokenScopeAndCursorPagesWithoutSkipsOrDuplicates() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String tenant = "tenant-audit-query";
        String aliceToken = tokens.issue(tenant, "workspace-1", "alice", "agent-1", 120).value();
        String bobToken = tokens.issue(tenant, "workspace-1", "bob", "agent-1", 120).value();
        String auditorToken = tokens.issue(
            tenant, "workspace-1", "auditor-1", "agent-1", 120, List.of("auditor")).value();
        String otherWorkspaceAuditor = tokens.issue(
            tenant, "workspace-2", "auditor-1", "agent-1", 120, List.of("auditor")).value();
        Principal alice = tokens.verify(aliceToken);
        Principal bob = tokens.verify(bobToken);
        SessionService sessions = context.getBean(SessionService.class);
        RunService runService = context.getBean(RunService.class);
        RunStore runStore = context.getBean(RunStore.class);

        AgentRun aliceRun = runService.start(alice,
            sessions.create(alice, "audit query a", null).sessionId(), "a", "audit-query-a").run();
        AgentRun bobRun = runService.start(bob,
            sessions.create(bob, "audit query b", null).sessionId(), "b", "audit-query-b").run();
        runService.claimForExecution(
            aliceRun.runId(), "audit-query-worker", Instant.now().plusSeconds(60));
        runService.claimForExecution(
            bobRun.runId(), "audit-query-worker", Instant.now().plusSeconds(60));
        Instant t0 = Instant.now().minusSeconds(30);
        Instant t1 = t0.plusSeconds(1);
        Instant t2 = t0.plusSeconds(2);
        Instant t3 = t0.plusSeconds(3);
        Instant t4 = t0.plusSeconds(4);
        runStore.appendToolEvent(aliceRun.runId(), "audit-query-worker",
            RunEventTypes.TOOL_CALL_STARTED, "call_a1", "lookup_customer", null, t0);
        runStore.appendToolEvent(aliceRun.runId(), "audit-query-worker",
            RunEventTypes.TOOL_CALL_COMPLETED, "call_a2", "lookup_customer", null, t1);
        runStore.appendToolEvent(aliceRun.runId(), "audit-query-worker",
            RunEventTypes.TOOL_CALL_FAILED, "call_a3", "lookup_customer", "safe failure", t2);
        runStore.appendToolEvent(bobRun.runId(), "audit-query-worker",
            RunEventTypes.TOOL_CALL_STARTED, "call_b1", "create_note", null, t3);
        runStore.appendToolEvent(bobRun.runId(), "audit-query-worker",
            RunEventTypes.TOOL_CALL_COMPLETED, "call_b2", "create_note", null, t4);

        HttpResponse<String> first = send("/v1/audit/tool-calls?limit=2", auditorToken);
        assertEquals(200, first.statusCode(), first.body());
        assertTrue(json.readTree(first.body()).isArray(), first.body());
        assertEquals(List.of("call_b2", "call_b1"), callIds(first));
        String cursor = first.headers().firstValue(AuditController.NEXT_CURSOR_HEADER).orElseThrow();
        HttpResponse<String> second = send(
            "/v1/audit/tool-calls?limit=2&cursor=" + cursor, auditorToken);
        assertEquals(List.of("call_a3", "call_a2"), callIds(second));
        String cursor2 = second.headers()
            .firstValue(AuditController.NEXT_CURSOR_HEADER).orElseThrow();
        HttpResponse<String> third = send(
            "/v1/audit/tool-calls?limit=2&cursor=" + cursor2, auditorToken);
        assertEquals(200, third.statusCode(), third.body());
        assertEquals(List.of("call_a1"), callIds(third));
        assertNull(third.headers().firstValue(AuditController.NEXT_CURSOR_HEADER).orElse(null));

        assertEquals(List.of("call_b2", "call_a2"), callIds(
            send("/v1/audit/tool-calls?eventType=tool.call.completed", auditorToken)));
        HttpResponse<String> byTool = send(
            "/v1/audit/tool-calls?toolName=lookup_customer&limit=2", auditorToken);
        assertEquals(List.of("call_a3", "call_a2"), callIds(byTool));
        String toolCursor =
            byTool.headers().firstValue(AuditController.NEXT_CURSOR_HEADER).orElseThrow();
        assertEquals(List.of("call_a1"), callIds(send(
            "/v1/audit/tool-calls?toolName=lookup_customer&limit=2&cursor=" + toolCursor,
            auditorToken)));
        assertEquals(List.of("call_b2", "call_b1"), callIds(
            send("/v1/audit/tool-calls?externalUserId=bob", auditorToken)));
        assertEquals(List.of("call_a3", "call_a2", "call_a1"), callIds(
            send("/v1/audit/tool-calls?runId=" + aliceRun.runId(), auditorToken)));
        assertEquals(List.of("call_a3", "call_a2"), callIds(
            send("/v1/audit/tool-calls?from=" + URLEncoder.encode(t1.toString(), StandardCharsets.UTF_8)
                    + "&to=" + URLEncoder.encode(t3.toString(), StandardCharsets.UTF_8),
                auditorToken)));
        String offsetFrom = URLEncoder.encode(
            OffsetDateTime.ofInstant(t1, ZoneOffset.ofHours(8)).toString(), StandardCharsets.UTF_8);
        String offsetTo = URLEncoder.encode(
            OffsetDateTime.ofInstant(t3, ZoneOffset.ofHours(8)).toString(), StandardCharsets.UTF_8);
        assertEquals(List.of("call_a3", "call_a2"), callIds(send(
            "/v1/audit/tool-calls?from=" + offsetFrom + "&to=" + offsetTo, auditorToken)));
        assertEquals(List.of("call_a2"), callIds(send(
            "/v1/audit/tool-calls?toolName=lookup_customer&eventType=tool.call.completed",
            auditorToken)));
        // Filters never widen the tenant/workspace/agent scope from the token.
        HttpResponse<String> otherScope = send(
            "/v1/audit/tool-calls?runId=" + aliceRun.runId(), otherWorkspaceAuditor);
        assertEquals(200, otherScope.statusCode(), otherScope.body());
        assertEquals(List.of(), callIds(otherScope));

        for (String invalidQuery : List.of(
            "eventType=message.delta",
            "from=not-a-time",
            "from=2026-12-24T10:00:03Z&to=2026-12-24T10:00:01Z",
            "cursor=not-a-cursor",
            "toolName=",
            "runId=" + "x".repeat(81)
        )) {
            assertEquals(400, send("/v1/audit/tool-calls?" + invalidQuery, auditorToken).statusCode(),
                invalidQuery);
        }
    }

    @Test
    void auditExportReturnsScopedCsvAndJsonLinesWithContinuation() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String tenant = "tenant-audit-export";
        String aliceToken = tokens.issue(tenant, "workspace-1", "alice", "agent-1", 120).value();
        String auditorToken = tokens.issue(
            tenant, "workspace-1", "auditor-1", "agent-1", 120, List.of("auditor")).value();
        String otherWorkspaceAuditor = tokens.issue(
            tenant, "workspace-2", "auditor-1", "agent-1", 120, List.of("auditor")).value();
        Principal alice = tokens.verify(aliceToken);
        SessionService sessions = context.getBean(SessionService.class);
        RunService runService = context.getBean(RunService.class);
        RunStore runStore = context.getBean(RunStore.class);
        AgentRun run = runService.start(alice,
            sessions.create(alice, "audit export", null).sessionId(), "export",
            "audit-export").run();
        runService.claimForExecution(
            run.runId(), "audit-export-worker", Instant.now().plusSeconds(60));
        Instant t0 = Instant.now().minusSeconds(30);
        runStore.appendToolEvent(run.runId(), "audit-export-worker",
            RunEventTypes.TOOL_CALL_STARTED, "call_e1", "lookup_customer", null, t0);
        runStore.appendToolEvent(run.runId(), "audit-export-worker",
            RunEventTypes.TOOL_CALL_COMPLETED, "call_e2", "lookup_customer", null,
            t0.plusSeconds(1));
        runStore.appendToolEvent(run.runId(), "audit-export-worker",
            RunEventTypes.TOOL_CALL_FAILED, "call_e3", "create_note", "safe failure",
            t0.plusSeconds(2));

        HttpResponse<String> csv = send(
            "/v1/audit/tool-calls/export?format=csv&maxRows=2", auditorToken);
        assertEquals(200, csv.statusCode(), csv.body());
        assertTrue(csv.headers().firstValue("Content-Type").orElse("")
            .startsWith("text/csv"), csv.headers().toString());
        assertEquals("attachment; filename=\"agentx-tool-call-audit.csv\"",
            csv.headers().firstValue("Content-Disposition").orElse(""));
        assertTrue(csv.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
        assertEquals("nosniff",
            csv.headers().firstValue("X-Content-Type-Options").orElse(""));
        String[] csvLines = csv.body().split("\r\n");
        assertEquals(3, csvLines.length, csv.body());
        assertEquals("runId,externalUserId,toolCallId,toolName,eventType,sequence,occurredAt",
            csvLines[0]);
        assertTrue(csvLines[1].contains("call_e3"), csvLines[1]);
        assertTrue(csvLines[2].contains("call_e2"), csvLines[2]);
        assertFalse(csv.body().contains("safe failure"));
        assertFalse(csv.body().contains("arguments"));
        String csvCursor =
            csv.headers().firstValue(AuditController.NEXT_CURSOR_HEADER).orElseThrow();
        HttpResponse<String> csvLast = send(
            "/v1/audit/tool-calls/export?format=csv&maxRows=2&cursor=" + csvCursor, auditorToken);
        assertEquals(200, csvLast.statusCode(), csvLast.body());
        String[] lastLines = csvLast.body().split("\r\n");
        assertEquals(2, lastLines.length, csvLast.body());
        assertTrue(lastLines[1].contains("call_e1"), lastLines[1]);
        assertNull(csvLast.headers().firstValue(AuditController.NEXT_CURSOR_HEADER).orElse(null));

        HttpResponse<String> jsonl = send(
            "/v1/audit/tool-calls/export?format=jsonl&maxRows=100", auditorToken);
        assertEquals(200, jsonl.statusCode(), jsonl.body());
        assertTrue(jsonl.headers().firstValue("Content-Type").orElse("")
            .startsWith("application/x-ndjson"), jsonl.headers().toString());
        assertEquals("attachment; filename=\"agentx-tool-call-audit.jsonl\"",
            jsonl.headers().firstValue("Content-Disposition").orElse(""));
        String[] jsonLines = jsonl.body().split("\n");
        assertEquals(3, jsonLines.length, jsonl.body());
        assertEquals("call_e3", json.readTree(jsonLines[0]).get("toolCallId").asString());
        assertEquals("call_e2", json.readTree(jsonLines[1]).get("toolCallId").asString());
        assertEquals("call_e1", json.readTree(jsonLines[2]).get("toolCallId").asString());
        for (String line : jsonLines) {
            JsonNode item = json.readTree(line);
            for (String field : List.of("runId", "externalUserId", "toolCallId", "toolName",
                "eventType", "sequence", "occurredAt")) {
                assertNotNull(item.get(field), field);
            }
            assertFalse(line.contains("arguments"), line);
            assertFalse(line.contains("safe failure"), line);
        }
        assertNull(jsonl.headers().firstValue(AuditController.NEXT_CURSOR_HEADER).orElse(null));

        HttpResponse<String> defaultFormat =
            send("/v1/audit/tool-calls/export?maxRows=1", auditorToken);
        assertEquals(200, defaultFormat.statusCode(), defaultFormat.body());
        assertTrue(defaultFormat.headers().firstValue("Content-Type").orElse("")
            .startsWith("text/csv"), defaultFormat.headers().toString());
        assertEquals(2, defaultFormat.body().split("\r\n").length, defaultFormat.body());
        assertTrue(defaultFormat.headers().firstValue(AuditController.NEXT_CURSOR_HEADER)
            .isPresent());

        HttpResponse<String> filtered = send(
            "/v1/audit/tool-calls/export?format=csv&toolName=lookup_customer", auditorToken);
        assertTrue(filtered.body().contains("call_e2"), filtered.body());
        assertTrue(filtered.body().contains("call_e1"), filtered.body());
        assertFalse(filtered.body().contains("call_e3"), filtered.body());

        HttpResponse<String> otherScope = send(
            "/v1/audit/tool-calls/export?format=jsonl&runId=" + run.runId(),
            otherWorkspaceAuditor);
        assertEquals(200, otherScope.statusCode(), otherScope.body());
        assertEquals("", otherScope.body());
        assertEquals(403,
            send("/v1/audit/tool-calls/export?format=csv", aliceToken).statusCode());
        for (String invalidQuery : List.of(
            "format=xml",
            "maxRows=0",
            "maxRows=5001",
            "cursor=not-a-cursor",
            "eventType=message.delta",
            "from=not-a-time"
        )) {
            assertEquals(400,
                send("/v1/audit/tool-calls/export?" + invalidQuery, auditorToken).statusCode(),
                invalidQuery);
        }
    }

    @Test
    void toolCallSummaryIsScopedAggregatedAndTimeBounded() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String tenant = "tenant-audit-summary";
        String aliceToken = tokens.issue(tenant, "workspace-1", "alice", "agent-1", 120).value();
        String bobToken = tokens.issue(tenant, "workspace-1", "bob", "agent-1", 120).value();
        String auditorToken = tokens.issue(
            tenant, "workspace-1", "auditor-1", "agent-1", 120, List.of("auditor")).value();
        String otherWorkspaceAuditor = tokens.issue(
            tenant, "workspace-2", "auditor-1", "agent-1", 120, List.of("auditor")).value();
        String otherTenantAuditor = tokens.issue(
            "tenant-audit-summary-other", "workspace-1", "auditor-1", "agent-1",
            120, List.of("auditor")).value();
        Principal alice = tokens.verify(aliceToken);
        Principal bob = tokens.verify(bobToken);
        SessionService sessions = context.getBean(SessionService.class);
        RunService runService = context.getBean(RunService.class);
        RunStore runStore = context.getBean(RunStore.class);

        AgentRun aliceRun = runService.start(alice,
            sessions.create(alice, "audit summary a", null).sessionId(),
            "a", "audit-summary-a").run();
        AgentRun bobRun = runService.start(bob,
            sessions.create(bob, "audit summary b", null).sessionId(),
            "b", "audit-summary-b").run();
        runService.claimForExecution(
            aliceRun.runId(), "audit-summary-worker", Instant.now().plusSeconds(120));
        runService.claimForExecution(
            bobRun.runId(), "audit-summary-worker", Instant.now().plusSeconds(120));
        Instant t0 = Instant.now().minusSeconds(60);
        Instant t1 = t0.plusSeconds(1);
        Instant t2 = t0.plusSeconds(2);
        Instant t3 = t0.plusSeconds(3);
        Instant t4 = t0.plusSeconds(4);
        runStore.appendToolEvent(aliceRun.runId(), "audit-summary-worker",
            RunEventTypes.TOOL_CALL_STARTED, "call_a1", "lookup_customer", null, t0);
        runStore.appendToolEvent(aliceRun.runId(), "audit-summary-worker",
            RunEventTypes.TOOL_CALL_COMPLETED, "call_a2", "lookup_customer", null, t1);
        runStore.appendToolEvent(aliceRun.runId(), "audit-summary-worker",
            RunEventTypes.TOOL_CALL_FAILED, "call_a3", "lookup_customer",
            "safe failure", t2);
        runStore.appendToolEvent(aliceRun.runId(), "audit-summary-worker",
            RunEventTypes.TOOL_CALL_STARTED, "call_a4", "create_note", null, t3);
        runStore.appendToolEvent(bobRun.runId(), "audit-summary-worker",
            RunEventTypes.TOOL_CALL_STARTED, "call_b1", "lookup_customer", null, t0);
        runStore.appendToolEvent(bobRun.runId(), "audit-summary-worker",
            RunEventTypes.TOOL_CALL_COMPLETED, "call_b2", "lookup_customer", null, t1);
        runStore.appendToolEvent(bobRun.runId(), "audit-summary-worker",
            RunEventTypes.TOOL_CALL_COMPLETED, "call_b3", "create_note", null, t2);

        String window = "from=" + encoded(t0) + "&to=" + encoded(t4);
        HttpResponse<String> response = send(
            "/v1/audit/tool-calls/summary?" + window, auditorToken);
        assertEquals(200, response.statusCode(), response.body());
        assertTrue(response.headers().firstValue(AuditController.NEXT_CURSOR_HEADER).isEmpty());
        JsonNode summary = json.readTree(response.body());
        assertEquals(7, summary.get("totalEvents").asLong(), response.body());
        assertEquals(3, summary.get("startedEvents").asLong(), response.body());
        assertEquals(3, summary.get("completedEvents").asLong(), response.body());
        assertEquals(1, summary.get("failedEvents").asLong(), response.body());
        JsonNode tools = summary.get("tools");
        assertEquals(2, tools.size(), response.body());
        assertEquals("lookup_customer", tools.get(0).get("toolName").asString());
        assertEquals(5, tools.get(0).get("totalEvents").asLong(), response.body());
        assertEquals(2, tools.get(0).get("startedEvents").asLong(), response.body());
        assertEquals(2, tools.get(0).get("completedEvents").asLong(), response.body());
        assertEquals(1, tools.get(0).get("failedEvents").asLong(), response.body());
        assertEquals("create_note", tools.get(1).get("toolName").asString());
        assertEquals(2, tools.get(1).get("totalEvents").asLong(), response.body());
        assertEquals(1, tools.get(1).get("startedEvents").asLong(), response.body());
        assertEquals(1, tools.get(1).get("completedEvents").asLong(), response.body());
        assertEquals(0, tools.get(1).get("failedEvents").asLong(), response.body());
        for (String leaked : List.of("call_a1", "call_b1", "safe failure", "arguments")) {
            assertFalse(response.body().contains(leaked), response.body());
        }

        JsonNode completed = json.readTree(send(
            "/v1/audit/tool-calls/summary?" + window
                + "&eventType=tool.call.completed", auditorToken).body());
        assertEquals(3, completed.get("totalEvents").asLong(), completed.toString());
        assertEquals(0, completed.get("startedEvents").asLong(), completed.toString());
        assertEquals(3, completed.get("completedEvents").asLong(), completed.toString());
        assertEquals(0, completed.get("failedEvents").asLong(), completed.toString());
        assertEquals("lookup_customer",
            completed.get("tools").get(0).get("toolName").asString());
        assertEquals(2, completed.get("tools").get(0).get("totalEvents").asLong());
        assertEquals("create_note", completed.get("tools").get(1).get("toolName").asString());

        JsonNode byTool = json.readTree(send(
            "/v1/audit/tool-calls/summary?" + window
                + "&toolName=lookup_customer", auditorToken).body());
        assertEquals(5, byTool.get("totalEvents").asLong(), byTool.toString());
        assertEquals(1, byTool.get("tools").size(), byTool.toString());
        assertEquals("lookup_customer", byTool.get("tools").get(0).get("toolName").asString());

        JsonNode bobSummary = json.readTree(send(
            "/v1/audit/tool-calls/summary?" + window
                + "&externalUserId=bob", auditorToken).body());
        assertEquals(3, bobSummary.get("totalEvents").asLong(), bobSummary.toString());
        assertEquals("lookup_customer",
            bobSummary.get("tools").get(0).get("toolName").asString());
        assertEquals(2, bobSummary.get("tools").get(0).get("totalEvents").asLong());
        assertEquals("create_note",
            bobSummary.get("tools").get(1).get("toolName").asString());

        JsonNode byRun = json.readTree(send(
            "/v1/audit/tool-calls/summary?" + window
                + "&runId=" + aliceRun.runId(), auditorToken).body());
        assertEquals(4, byRun.get("totalEvents").asLong(), byRun.toString());
        assertEquals("lookup_customer", byRun.get("tools").get(0).get("toolName").asString());
        assertEquals(3, byRun.get("tools").get(0).get("totalEvents").asLong());

        JsonNode subWindow = json.readTree(send(
            "/v1/audit/tool-calls/summary?from=" + encoded(t1) + "&to=" + encoded(t3),
            auditorToken).body());
        assertEquals(4, subWindow.get("totalEvents").asLong(), subWindow.toString());
        assertEquals(0, subWindow.get("startedEvents").asLong(), subWindow.toString());
        assertEquals(3, subWindow.get("completedEvents").asLong(), subWindow.toString());
        assertEquals(1, subWindow.get("failedEvents").asLong(), subWindow.toString());
        assertEquals("lookup_customer",
            subWindow.get("tools").get(0).get("toolName").asString());
        assertEquals(3, subWindow.get("tools").get(0).get("totalEvents").asLong());
        assertEquals("create_note",
            subWindow.get("tools").get(1).get("toolName").asString());

        for (String foreignAuditor : List.of(otherWorkspaceAuditor, otherTenantAuditor)) {
            HttpResponse<String> foreign = send(
                "/v1/audit/tool-calls/summary?" + window
                    + "&runId=" + aliceRun.runId(), foreignAuditor);
            assertEquals(200, foreign.statusCode(), foreign.body());
            JsonNode foreignSummary = json.readTree(foreign.body());
            assertEquals(0, foreignSummary.get("totalEvents").asLong(), foreign.body());
            assertEquals(0, foreignSummary.get("tools").size(), foreign.body());
        }
        assertEquals(403, send("/v1/audit/tool-calls/summary?" + window, aliceToken)
            .statusCode());

        String longWindow = "from=" + encoded(t0) + "&to="
            + encoded(t0.plusSeconds(31L * 24 * 3600));
        assertEquals(200, send("/v1/audit/tool-calls/summary?" + longWindow, auditorToken)
            .statusCode());
        JsonNode zeroWindow = json.readTree(send(
            "/v1/audit/tool-calls/summary?from=" + encoded(t0) + "&to=" + encoded(t0),
            auditorToken).body());
        assertEquals(0, zeroWindow.get("totalEvents").asLong(), zeroWindow.toString());
        assertEquals(0, zeroWindow.get("tools").size(), zeroWindow.toString());

        String tooLongWindow = "from=" + encoded(t0) + "&to="
            + encoded(t0.plusSeconds(31L * 24 * 3600 + 1));
        for (String invalidQuery : List.of(
            "to=" + encoded(t4),
            "from=" + encoded(t0),
            tooLongWindow,
            "from=" + encoded(t2) + "&to=" + encoded(t1),
            "from=" + encoded(t0) + "&to=" + encoded(t4) + "&eventType=message.delta",
            "from=" + encoded(t0) + "&to=" + encoded(t4) + "&toolName=",
            "from=not-a-time&to=" + encoded(t4),
            "from=" + encoded(t0) + "&to=" + encoded(t4) + "&runId=" + "x".repeat(81)
        )) {
            assertEquals(400, send("/v1/audit/tool-calls/summary?" + invalidQuery,
                auditorToken).statusCode(), invalidQuery);
        }
    }

    private static String encoded(Instant instant) {
        return URLEncoder.encode(instant.toString(), StandardCharsets.UTF_8);
    }

    private List<String> callIds(HttpResponse<String> response) throws Exception {
        assertEquals(200, response.statusCode(), response.body());
        JsonNode body = json.readTree(response.body());
        List<String> ids = new ArrayList<>();
        for (JsonNode item : body) {
            ids.add(item.get("toolCallId").asString());
        }
        return ids;
    }

    private HttpResponse<String> send(String path, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token)
            .GET()
            .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
