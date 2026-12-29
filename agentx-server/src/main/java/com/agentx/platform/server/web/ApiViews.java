package com.agentx.platform.server.web;

import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.approval.ToolApproval;
import com.agentx.platform.core.audit.ToolCallAudit;
import com.agentx.platform.core.audit.ToolCallAuditSummary;
import com.agentx.platform.core.audit.ToolCallAuditTimeline;
import com.agentx.platform.core.audit.ToolCallAuditToolSummary;
import com.agentx.platform.core.execution.WriteExecutionRecord;
import com.agentx.platform.core.session.AgentSession;
import com.agentx.platform.protocol.RunView;
import com.agentx.platform.protocol.KnowledgeCitationView;
import com.agentx.platform.core.runtime.RetrievalCitation;
import com.agentx.platform.protocol.SessionView;
import com.agentx.platform.protocol.ToolApprovalView;
import com.agentx.platform.protocol.ToolCallAuditView;
import com.agentx.platform.protocol.ToolCallAuditToolSummaryView;
import com.agentx.platform.protocol.ToolCallAuditSummaryView;
import com.agentx.platform.protocol.ToolCallAuditBucketView;
import com.agentx.platform.protocol.ToolCallAuditTimelineView;
import com.agentx.platform.protocol.WriteExecutionView;

import java.util.List;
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
        return run(run, List.of());
    }

    static RunView run(AgentRun run, List<RetrievalCitation> citations) {
        return new RunView(
            run.runId(),
            run.sessionId(),
            run.status().name().toLowerCase(Locale.ROOT),
            run.reply(),
            run.error(),
            run.createdAt(),
            run.completedAt(),
            run.agentVersion(),
            citations == null ? List.of() : citations.stream()
                .map(citation -> new KnowledgeCitationView(
                    citation.documentId(),
                    citation.documentName(),
                    citation.chunkId(),
                    citation.parentChunkId(),
                    citation.headingPath(),
                    citation.locator(),
                    citation.excerpt()))
                .toList()
        );
    }

    static ToolApprovalView approval(
        ToolApproval approval,
        int approvalsReceived,
        int requiredApprovals
    ) {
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
            approval.error(),
            approval.decisionReason(),
            approvalsReceived,
            requiredApprovals
        );
    }

    static WriteExecutionView writeExecution(WriteExecutionRecord execution) {
        return new WriteExecutionView(
            execution.executionId(),
            execution.approvalId(),
            execution.runId(),
            execution.toolCallId(),
            execution.toolName(),
            execution.status().name().toLowerCase(Locale.ROOT),
            execution.idempotencyKey(),
            execution.receiptDigest(),
            execution.failureClass() == null
                ? null
                : execution.failureClass().name().toLowerCase(Locale.ROOT),
            execution.attemptCount(),
            execution.createdAt(),
            execution.updatedAt(),
            execution.finishedAt(),
            execution.resolvedBy(),
            execution.resolvedAt(),
            execution.resolutionNote()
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

    static ToolCallAuditSummaryView toolCallAuditSummary(ToolCallAuditSummary summary) {
        return new ToolCallAuditSummaryView(
            summary.totalEvents(),
            summary.startedEvents(),
            summary.completedEvents(),
            summary.failedEvents(),
            summary.tools().stream().map(ApiViews::toolCallAuditToolSummary).toList()
        );
    }

    static ToolCallAuditTimelineView toolCallAuditTimeline(ToolCallAuditTimeline timeline) {
        return new ToolCallAuditTimelineView(
            timeline.from(),
            timeline.to(),
            timeline.bucket(),
            timeline.buckets().stream()
                .map(bucket -> new ToolCallAuditBucketView(
                    bucket.bucketStart(),
                    toolCallAuditSummary(bucket.summary())))
                .toList()
        );
    }

    private static ToolCallAuditToolSummaryView toolCallAuditToolSummary(
        ToolCallAuditToolSummary summary
    ) {
        return new ToolCallAuditToolSummaryView(
            summary.toolName(),
            summary.totalEvents(),
            summary.startedEvents(),
            summary.completedEvents(),
            summary.failedEvents()
        );
    }
}
