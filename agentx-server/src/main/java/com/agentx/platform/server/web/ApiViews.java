package com.agentx.platform.server.web;

import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.protocol.RunView;
import com.agentx.platform.protocol.SessionView;
import com.agentx.platform.protocol.ToolApprovalView;
import com.agentx.platform.protocol.ToolCallAuditView;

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

    static ToolApprovalView approval(ToolApproval approval) {
        return new ToolApprovalView(
            approval.approvalId(),
            approval.runId(),
            approval.toolCallId(),
            approval.toolName(),
            approval.arguments(),
            approval.status().name().toLowerCase(Locale.ROOT),
            approval.createdAt(),
            approval.decidedAt(),
            approval.decidedBy(),
            approval.completedAt(),
            approval.error()
        );
    }

    static ToolCallAuditView toolCallAudit(ToolCallAudit audit) {
        return new ToolCallAuditView(
            audit.runId(),
            audit.externalUserId(),
            audit.toolCallId(),
            audit.toolName(),
            audit.eventType(),
            audit.sequence(),
            audit.occurredAt()
        );
    }
}
