package com.agentx.platform.server;

import com.agentx.platform.core.agent.AgentDetail;
import com.agentx.platform.core.agent.AgentDraftInput;
import com.agentx.platform.core.agent.AgentService;
import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.knowledge.DocumentStatus;
import com.agentx.platform.core.knowledge.KnowledgeBase;
import com.agentx.platform.core.knowledge.KnowledgeChunkConfig;
import com.agentx.platform.core.knowledge.KnowledgeDocument;
import com.agentx.platform.core.knowledge.KnowledgeService;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEventTypes;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnowledgeRagRuntimeAcceptanceTest {

    private static final String SIGNING_SECRET =
        "synthetic-rag-acceptance-signing-secret-1234567890";
    private static final String ADMIN_KEY =
        "synthetic-rag-acceptance-admin-key-1234567890";

    @Test
    void uploadedKnowledgeBecomesCommitCitationsThroughPinnedAgentSearch() throws Exception {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(
            AgentxPlatformApplication.class).run(
            "--server.port=0",
            "--agentx.security.signing-secret=" + SIGNING_SECRET,
            "--agentx.security.admin-key=" + ADMIN_KEY,
            "--agentx.runtime=contract",
            "--agentx.knowledge.enabled=true",
            "--agentx.knowledge.ingestion.poll-interval-ms=50",
            "--agentx.knowledge.ingestion.lease-ttl-ms=5000",
            "--agentx.worker.enabled=true",
            "--agentx.worker.poll-interval-ms=50",
            "--agentx.worker.lease-ttl-ms=2000",
            "--agentx.console.enabled=false",
            "--spring.datasource.url=jdbc:h2:mem:rag_acceptance;MODE=PostgreSQL;"
                + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            "--spring.datasource.username=sa",
            "--spring.datasource.password="
        )) {
            KnowledgeService knowledge = context.getBean(KnowledgeService.class);
            KnowledgeBase base = knowledge.createBase(
                "tenant-rag", "workspace-rag", "Orders", "Order handbook",
                KnowledgeChunkConfig.defaults(), List.of(),
                "contract-embedding", "admin");
            KnowledgeDocument document = knowledge.uploadDocument(
                "tenant-rag", "workspace-rag", base.kbId(), "orders.md",
                "text/markdown",
                "订单状态查询说明：可通过订单号查询待支付和已完成状态。"
                    .getBytes(StandardCharsets.UTF_8));
            awaitDocument(knowledge, base.kbId(), document.documentId());

            AgentService agents = context.getBean(AgentService.class);
            AgentDetail detail = agents.create(
                "tenant-rag", "workspace-rag", "rag-agent", "admin",
                new AgentDraftInput(
                    "RAG Agent", "Bound to orders", "Use the knowledge tool.",
                    "default", List.of(), List.of(base.kbId()), 5, 0.0, 4_000));
            agents.publish("tenant-rag", "workspace-rag", "rag-agent",
                detail.record().draft().revision(), "publisher");

            EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
            Principal principal = tokens.verify(tokens.issue(
                "tenant-rag", "workspace-rag", "alice", "rag-agent", 120).value());
            SessionService sessions = context.getBean(SessionService.class);
            RunService runs = context.getBean(RunService.class);
            String sessionId = sessions.create(principal, "rag acceptance", null).sessionId();
            AgentRun queued = runs.start(
                principal, sessionId, "订单状态查询", "rag-acceptance").run();
            AgentRun completed = awaitRun(runs, principal, queued.runId());

            assertEquals(RunStatus.SUCCEEDED, completed.status(), completed.error());
            assertNotNull(completed.agentVersion());
            assertTrue(completed.reply().contains("knowledge_hits=1"), completed.reply());
            var citations = runs.citations(completed.runId());
            assertEquals(1, citations.size());
            assertEquals("orders.md", citations.get(0).documentName());
            assertEquals("line:1-1", citations.get(0).locator());
            assertTrue(citations.get(0).excerpt().length() <= 300);
            assertTrue(runs.events(principal, completed.runId()).stream().anyMatch(event ->
                RunEventTypes.RETRIEVAL_COMPLETED.equals(event.type())));
        }
    }

    private static void awaitDocument(
        KnowledgeService knowledge,
        String kbId,
        String documentId
    ) {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            KnowledgeDocument current = knowledge.requireDocument(
                "tenant-rag", "workspace-rag", kbId, documentId);
            if (current.status() == DocumentStatus.READY) {
                return;
            }
            if (current.status() == DocumentStatus.FAILED) {
                throw new AssertionError("Knowledge ingestion failed: " + current.errorCode());
            }
            sleep();
        }
        throw new AssertionError("Knowledge document did not become READY");
    }

    private static AgentRun awaitRun(
        RunService runs,
        Principal principal,
        String runId
    ) {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            AgentRun run = runs.requireOwned(principal, runId);
            if (run.status().isTerminal()) {
                return run;
            }
            sleep();
        }
        throw new AssertionError("RAG run did not reach a terminal state");
    }

    private static void sleep() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }
}
