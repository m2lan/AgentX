package com.agentx.platform.server.audit;

import com.agentx.platform.core.audit.AuditSiemCursorStore;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.audit.ToolCallAuditCursor;
import com.agentx.platform.core.audit.ToolCallAuditForwardService;
import com.agentx.platform.core.audit.ToolCallAuditForwardStore;
import com.agentx.platform.core.audit.ToolCallAuditService;
import com.agentx.platform.core.error.PlatformException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditSiemSchedulerTest {

    private static final Instant NOW = Instant.parse("2026-12-25T09:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void advancesDurableCursorAcrossPagesAndPicksUpLaterEvents() throws Exception {
        ArrayList<ToolCallAudit> rows = new ArrayList<>(List.of(
            audit("r1", 1, "call_1", "tool.call.started", NOW.plusSeconds(1)),
            audit("r1", 2, "call_1", "tool.call.completed", NOW.plusSeconds(2)),
            audit("r2", 1, "call_2", "tool.call.failed", NOW.plusSeconds(3))
        ));
        InMemoryCursorStore cursors = new InMemoryCursorStore();
        try (Webhook webhook = new Webhook();
             AuditSiemScheduler scheduler = scheduler(
                 new InMemoryForwardStore(rows), cursors, webhook.uri(), 2)) {
            AuditSiemScheduler.Tick first = scheduler.runOnce();
            assertEquals(2, first.rows());
            assertTrue(first.delivered());
            assertFalse(first.skipped());
            AuditSiemRuntimeStatus runtime = scheduler.runtimeStatus();
            assertEquals(NOW, runtime.lastAttemptAt());
            assertEquals(NOW, runtime.lastSuccessAt());
            assertNull(runtime.lastError());
            assertEquals(2, runtime.lastRows());
            assertFalse(runtime.lastLeaseSkipped());
            assertEquals(1, webhook.requests.size());
            assertEquals(2, webhook.requests.get(0).split("\n").length);
            assertNotNullAndDistinct(cursors.cursor());

            webhook.status.set(503);
            assertThrows(PlatformException.class, scheduler::runOnce);
            assertEquals(2, webhook.requests.size());
            assertFalse(cursors.isLeased());
            AuditSiemRuntimeStatus failed = scheduler.runtimeStatus();
            assertEquals(NOW, failed.lastFailureAt());
            assertEquals("PlatformException", failed.lastError());
            assertEquals(2, failed.lastRows());
            String afterFailure = cursors.cursor();

            webhook.status.set(204);
            AuditSiemScheduler.Tick second = scheduler.runOnce();
            assertEquals(1, second.rows());
            assertEquals(3, webhook.requests.size());
            assertEquals(1, webhook.requests.get(2).split("\n").length);
            assertNotNullAndDistinct(cursors.cursor());
            assertFalse(afterFailure.equals(cursors.cursor()));

            rows.add(audit("r3", 1, "call_3", "tool.call.started", NOW.plusSeconds(4)));
            AuditSiemScheduler.Tick third = scheduler.runOnce();
            assertEquals(1, third.rows());
            assertEquals(4, webhook.requests.size());
            assertTrue(webhook.requests.get(3).contains("r3"));

            AuditSiemScheduler.Tick empty = scheduler.runOnce();
            assertEquals(0, empty.rows());
            assertFalse(empty.delivered());
            assertEquals(4, webhook.requests.size());
            assertFalse(cursors.isLeased());
        }
    }

    @Test
    void skipsWhileAnotherOwnerHoldsTheLeaseAndReportsDeliveryFailure() throws Exception {
        ArrayList<ToolCallAudit> rows = new ArrayList<>(List.of(
            audit("r1", 1, "call_1", "tool.call.started", NOW.plusSeconds(1))
        ));
        InMemoryCursorStore cursors = new InMemoryCursorStore();
        try (Webhook webhook = new Webhook();
             AuditSiemScheduler scheduler = scheduler(
                 new InMemoryForwardStore(rows), cursors, webhook.uri(), 10)) {
            assertTrue(cursors.tryClaim("other", NOW, NOW.plusSeconds(30)).isPresent());
            AuditSiemScheduler.Tick skipped = scheduler.runOnce();
            assertTrue(skipped.skipped());
            assertEquals(0, skipped.rows());
            assertEquals(0, webhook.requests.size());
            assertTrue(scheduler.runtimeStatus().lastLeaseSkipped());
            cursors.release("other", NOW.plusSeconds(1));

            webhook.status.set(503);
            assertThrows(PlatformException.class, scheduler::runOnce);
            assertEquals(1, webhook.requests.size());
            assertFalse(cursors.isLeased());
            assertNull(cursors.cursor());

            webhook.status.set(204);
            AuditSiemScheduler.Tick delivered = scheduler.runOnce();
            assertEquals(1, delivered.rows());
            assertTrue(delivered.delivered());
            assertEquals(2, webhook.requests.size());
        }
    }

    private static ToolCallAudit audit(
        String runId,
        long sequence,
        String toolCallId,
        String eventType,
        Instant occurredAt
    ) {
        return new ToolCallAudit(
            runId, "alice", toolCallId, "lookup_customer", eventType, sequence, occurredAt);
    }

    private static void assertNotNullAndDistinct(String value) {
        assertTrue(value != null && !value.isBlank());
        assertEquals(value, ToolCallAuditCursor.decode(value).encode());
    }

    private static AuditSiemScheduler scheduler(
        ToolCallAuditForwardStore forward,
        AuditSiemCursorStore cursors,
        URI webhook,
        int maxRows
    ) {
        AuditSiemSettings settings = new AuditSiemSettings(
            webhook, null, Duration.ofSeconds(2), maxRows);
        AuditSiemDeliveryService delivery = new AuditSiemDeliveryService(
            new ToolCallAuditService((tenant, workspace, agent, filter, after, limit) -> List.of()),
            settings,
            JSON
        );
        return new AuditSiemScheduler(
            new ToolCallAuditForwardService(forward),
            delivery,
            cursors,
            new AuditSiemScheduleSettings(
                "tenant-a", "workspace-1", "agent-1",
                Duration.ofSeconds(1), Duration.ofSeconds(10)),
            settings,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    private static final class InMemoryForwardStore implements ToolCallAuditForwardStore {

        private final List<ToolCallAudit> rows;

        private InMemoryForwardStore(List<ToolCallAudit> rows) {
            this.rows = rows;
        }

        @Override
        public List<ToolCallAudit> findToolCallsAscending(
            String tenantId,
            String workspaceId,
            String agentId,
            ToolCallAuditCursor after,
            int limit
        ) {
            assertEquals("tenant-a", tenantId);
            assertEquals("workspace-1", workspaceId);
            assertEquals("agent-1", agentId);
            int start = 0;
            if (after != null) {
                for (int index = 0; index < rows.size(); index++) {
                    ToolCallAudit row = rows.get(index);
                    if (row.occurredAt().equals(after.occurredAt())
                        && row.sequence() == after.sequence()
                        && row.runId().equals(after.runId())) {
                        start = index + 1;
                        break;
                    }
                }
            }
            return List.copyOf(rows.subList(start, Math.min(rows.size(), start + limit)));
        }
    }

    private static final class InMemoryCursorStore implements AuditSiemCursorStore {

        private String owner;
        private Instant lockedUntil;
        private String cursor;

        @Override
        public Optional<ClaimedCursor> tryClaim(String newOwner, Instant now, Instant leaseUntil) {
            if (owner != null && lockedUntil != null && lockedUntil.isAfter(now)) {
                return Optional.empty();
            }
            owner = newOwner;
            lockedUntil = leaseUntil;
            return Optional.of(new ClaimedCursor(cursor));
        }

        @Override
        public boolean complete(String expectedOwner, String cursorToken, Instant now) {
            if (!expectedOwner.equals(owner) || lockedUntil == null || !lockedUntil.isAfter(now)) {
                return false;
            }
            cursor = cursorToken;
            owner = null;
            lockedUntil = null;
            return true;
        }

        @Override
        public void release(String expectedOwner, Instant now) {
            if (expectedOwner.equals(owner)) {
                owner = null;
                lockedUntil = null;
            }
        }

        private boolean isLeased() {
            return owner != null;
        }

        private String cursor() {
            return cursor;
        }
    }

    private static final class Webhook implements AutoCloseable {

        private final HttpServer server;
        private final List<String> requests = new CopyOnWriteArrayList<>();
        private final AtomicInteger status = new AtomicInteger(204);

        private Webhook() throws IOException {
            server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/siem", this::handle);
            server.start();
        }

        private void handle(HttpExchange exchange) throws IOException {
            requests.add(new String(exchange.getRequestBody().readAllBytes()));
            int responseStatus = status.get();
            byte[] response = responseStatus >= 400
                ? "synthetic-siem-error".getBytes()
                : new byte[0];
            exchange.sendResponseHeaders(responseStatus, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        }

        private URI uri() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/siem");
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
