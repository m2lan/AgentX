package com.agentx.platform.server;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunStatus;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.core.session.SessionService;
import com.agentx.platform.protocol.RunEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.nio.file.Path;
import java.util.List;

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
        String databaseUrl = "jdbc:h2:file:" + dataDirectory.resolve("agentx").toAbsolutePath()
            .toString().replace('\\', '/')
            + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_ON_EXIT=FALSE";

        String sessionId;
        String runId;
        try (ConfigurableApplicationContext first = start(databaseUrl)) {
            Principal principal = verifyPrincipal(first);
            AgentSession session = first.getBean(SessionService.class)
                .create(principal, "Persisted", java.util.Map.of("page", "customer:42"));
            AgentRun run = first.getBean(RunService.class)
                .execute(principal, session.sessionId(), "hello");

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

    private static Principal verifyPrincipal(ConfigurableApplicationContext context) {
        EmbedTokenService tokens = context.getBean(EmbedTokenService.class);
        String token = tokens.issue("tenant-restart", "workspace-1", "alice", "agent-1", 300).value();
        return tokens.verify(token);
    }

    private static ConfigurableApplicationContext start(String databaseUrl) {
        return new SpringApplicationBuilder(AgentxPlatformApplication.class)
            .web(WebApplicationType.NONE)
            .run(
                "--agentx.security.signing-secret=" + SIGNING_SECRET,
                "--agentx.security.admin-key=" + ADMIN_KEY,
                "--spring.datasource.url=" + databaseUrl,
                "--spring.datasource.username=sa",
                "--spring.datasource.password="
            );
    }
}
