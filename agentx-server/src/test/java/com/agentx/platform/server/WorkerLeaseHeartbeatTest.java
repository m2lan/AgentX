package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.session.SessionService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorkerLeaseHeartbeatTest {

    private static final String SECRET = String.join(
        "-", "heartbeat", "test", "signing", "secret", "0123456789", "abcdef");
    private static final String ADMIN_KEY = String.join(
        "-", "heartbeat", "test", "admin", "key", "0123456789", "abcdef");

    private static ConfigurableApplicationContext context;

    @BeforeAll
    static void startPlatform() {
        context = new SpringApplicationBuilder(AgentxPlatformApplication.class)
            .web(WebApplicationType.NONE)
            .run(
                "--agentx.security.signing-secret=" + SECRET,
                "--agentx.security.admin-key=" + ADMIN_KEY,
                "--agentx.worker.poll-interval-ms=20",
                "--agentx.worker.lease-ttl-ms=300",
                "--agentx.runtime.echo-delay-ms=60",
                "--spring.datasource.url=jdbc:h2:mem:lease_heartbeat;MODE=PostgreSQL;"
                    + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "--spring.datasource.username=sa",
                "--spring.datasource.password="
            );
    }

    @AfterAll
    static void stopPlatform() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void heartbeatKeepsALongRunningRunAliveBeyondItsInitialLease() throws Exception {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        Principal principal = tokens.verify(
            tokens.issue("tenant-a", "workspace-1", "alice", "agent-1", 60).value());
        String sessionId = context.getBean(SessionService.class)
            .create(principal, "heartbeat", null).sessionId();
        RunService runs = context.getBean(RunService.class);
        String runId = runs.start(principal, sessionId, "lease-".repeat(40), "heartbeat-run")
            .run().runId();

        AgentRun run = runs.requireOwned(principal, runId);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!run.status().isTerminal() && System.nanoTime() < deadline) {
            Thread.sleep(50);
            run = runs.requireOwned(principal, runId);
        }

        assertEquals(RunStatus.SUCCEEDED, run.status(),
            "A live worker should renew its lease while the runtime is still producing");
    }
}
