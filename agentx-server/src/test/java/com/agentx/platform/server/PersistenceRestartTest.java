package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.run.RunStore;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PersistenceRestartTest {

    private static final String SIGNING_SECRET = String.join(
        "-", "restart", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "restart", "test", "admin", "key", "0123456789", "abcdef");

    @TempDir
    static Path dataDirectory;

    @Test
    void sessionRunAndEventsSurviveAProcessStyleRestart() {
        String databaseUrl = "jdbc:sqlite:" + dataDirectory.resolve("agentx.db").toAbsolutePath()
            .toString().replace('\\', '/');

        String sessionId;
        String runId;
        try (ConfigurableApplicationContext first = start(databaseUrl)) {
            Principal principal = verifyPrincipal(first);
            AgentSession session = first.getBean(SessionService.class)
                .create(principal, "Persisted", java.util.Map.of("page", "customer:42"));
            RunService runs = first.getBean(RunService.class);
            AgentRun queued = runs.start(principal, session.sessionId(), "hello", "restart-key").run();
            AgentRun claimed = runs.claimForExecution(
                queued.runId(), "restart-worker", Instant.now().plusSeconds(30));
            AgentRun run = runs.executeClaimed(claimed, "restart-worker");

            sessionId = session.sessionId();
            runId = run.runId();
            assertEquals(RunStatus.SUCCEEDED, run.status());
        }

        try (ConfigurableApplicationContext second = start(databaseUrl)) {
            Principal principal = verifyPrincipal(second);
            AgentSession session = second.getBean(SessionService.class)
                .requireOwned(principal, sessionId);
            AgentRun run = second.getBean(RunService.class).requireOwned(principal, runId);
            List<RunEvent> events = second.getBean(RunService.class).events(principal, runId);

            assertEquals("customer:42", session.context().get("page"));
            assertEquals(RunStatus.SUCCEEDED, run.status());
            assertEquals("AgentX echo: hello", run.reply());
            assertTrue(events.stream().anyMatch(event -> "run.completed".equals(event.type())));
        }
    }

    @Test
    void runningRunWithExpiredLeaseIsFailedAfterRestart() throws Exception {
        String databaseUrl = "jdbc:sqlite:" + dataDirectory.resolve("agentx-orphan.db").toAbsolutePath()
            .toString().replace('\\', '/');
        String runId;
        try (ConfigurableApplicationContext first = start(databaseUrl, false)) {
            Principal principal = verifyPrincipal(first);
            AgentSession session = first.getBean(SessionService.class)
                .create(principal, "Orphaned run", java.util.Map.of());
            runId = first.getBean(RunService.class)
                .start(principal, session.sessionId(), "hello", "orphan-run").run().runId();
            Instant past = Instant.now().minusSeconds(30);
            first.getBean(RunStore.class)
                .markRunning(runId, "dead-worker", past, past.plusSeconds(5));
        }

        try (ConfigurableApplicationContext second = start(databaseUrl, true)) {
            RunService runs = second.getBean(RunService.class);
            Principal principal = verifyPrincipal(second);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            AgentRun run = runs.requireOwned(principal, runId);
            while (!run.status().isTerminal() && System.nanoTime() < deadline) {
                Thread.sleep(50);
                run = runs.requireOwned(principal, runId);
            }

            assertEquals(RunStatus.FAILED, run.status());
            assertEquals(RunStore.LEASE_EXPIRED_ERROR, run.error());
            assertTrue(runs.events(principal, runId).stream()
                .anyMatch(event -> "run.failed".equals(event.type())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    void queuedRunIsPickedUpAfterAServiceRestart() {
        String databaseUrl = "jdbc:sqlite:" + dataDirectory.resolve("agentx-queue.db").toAbsolutePath()
            .toString().replace('\\', '/');

        String runId;
        try (ConfigurableApplicationContext first = start(databaseUrl, false)) {
            Principal principal = verifyPrincipal(first);
            AgentSession session = first.getBean(SessionService.class)
                .create(principal, "Queued before restart", java.util.Map.of());
            runId = first.getBean(RunService.class)
                .start(principal, session.sessionId(), "hello", "queued-restart").run().runId();
            assertEquals(RunStatus.QUEUED,
                first.getBean(RunService.class).requireOwned(principal, runId).status());
        }

        try (ConfigurableApplicationContext second = start(databaseUrl, true)) {
            RunService runs = second.getBean(RunService.class);
            Principal principal = verifyPrincipal(second);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            AgentRun run = runs.requireOwned(principal, runId);
            while (!run.status().isTerminal() && System.nanoTime() < deadline) {
                Thread.sleep(50);
                run = runs.requireOwned(principal, runId);
            }

            assertEquals(RunStatus.SUCCEEDED, run.status());
            assertEquals("AgentX echo: hello", run.reply());
            assertTrue(runs.events(principal, runId).stream()
                .anyMatch(event -> "run.completed".equals(event.type())));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static Principal verifyPrincipal(ConfigurableApplicationContext context) {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String token = tokens.issue("tenant-restart", "workspace-1", "alice", "agent-1", 300).value();
        return tokens.verify(token);
    }

    private static ConfigurableApplicationContext start(String databaseUrl) {
        return start(databaseUrl, false);
    }

    private static ConfigurableApplicationContext start(String databaseUrl, boolean workerEnabled) {
        return new SpringApplicationBuilder(AgentxPlatformApplication.class)
            .web(WebApplicationType.NONE)
            .run(
                "--agentx.security.signing-secret=" + SIGNING_SECRET,
                "--agentx.security.admin-key=" + ADMIN_KEY,
                "--agentx.worker.enabled=" + workerEnabled,
                "--agentx.worker.poll-interval-ms=20",
                "--spring.datasource.url=" + databaseUrl
            );
    }
}
