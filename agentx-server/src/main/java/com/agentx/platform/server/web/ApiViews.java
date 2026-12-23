package com.agentx.platform.server.web;

import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.protocol.RunView;
import com.agentx.platform.protocol.SessionView;

import java.util.Locale;

final class ApiViews {

    private ApiViews() {
    }

    static SessionView session(AgentSession session) {
        return new SessionView(
            session.sessionId(),
            session.tenantId(),
            session.workspaceId(),
            session.agentId(),
            session.externalUserId(),
            session.title(),
            session.context(),
            session.createdAt(),
            session.updatedAt()
        );
    }

    static RunView run(AgentRun run) {
        return new RunView(
            run.runId(),
            run.sessionId(),
            run.status().name().toLowerCase(Locale.ROOT),
            run.reply(),
            run.error(),
            run.createdAt(),
            run.completedAt()
        );
    }
}
