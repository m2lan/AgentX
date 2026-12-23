package com.agentx.platform.server.config;

import com.agentx.platform.core.auth.EmbedTokenService;
import com.agentx.platform.core.run.InMemoryRunEventStore;
import com.agentx.platform.core.run.InMemoryRunRepository;
import com.agentx.platform.core.run.RunEventStore;
import com.agentx.platform.core.run.RunRepository;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.runtime.AgentRuntime;
import com.agentx.platform.core.session.InMemorySessionRepository;
import com.agentx.platform.core.session.SessionRepository;
import com.agentx.platform.core.session.SessionService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class PlatformConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    EmbedTokenService embedTokenService(
        @Value("${agentx.security.signing-secret}") String signingSecret,
        Clock clock
    ) {
        return new EmbedTokenService(signingSecret, clock);
    }

    @Bean
    SessionRepository sessionRepository() {
        return new InMemorySessionRepository();
    }

    @Bean
    SessionService sessionService(SessionRepository sessions, Clock clock) {
        return new SessionService(sessions, clock);
    }

    @Bean
    RunRepository runRepository() {
        return new InMemoryRunRepository();
    }

    @Bean
    RunEventStore runEventStore(Clock clock) {
        return new InMemoryRunEventStore(clock);
    }

    @Bean
    RunService runService(
        SessionService sessions,
        RunRepository runs,
        RunEventStore events,
        AgentRuntime runtime,
        Clock clock
    ) {
        return new RunService(sessions, runs, events, runtime, clock);
    }
}
