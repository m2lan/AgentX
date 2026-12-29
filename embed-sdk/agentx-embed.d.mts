export class AgentXEmbedError extends Error {
  readonly status: number;
  readonly code: string | null;
  constructor(message: string, options?: { status?: number; code?: string | null });
}

export interface SessionView {
  sessionId: string;
  title: string | null;
  [key: string]: unknown;
}

export interface KnowledgeCitation {
  documentId: string;
  documentName: string;
  chunkId: string;
  parentChunkId: string | null;
  headingPath: string;
  locator: string;
  excerpt: string;
}

export interface RunView {
  runId: string;
  sessionId: string;
  status: 'queued' | 'running' | 'succeeded' | 'failed' | 'cancelled';
  reply: string | null;
  error: string | null;
  citations?: KnowledgeCitation[];
  [key: string]: unknown;
}

export interface RunEvent {
  sequence: number;
  type: string;
  [key: string]: unknown;
}

export interface ToolApprovalView {
  approvalId: string;
  runId: string;
  toolCallId: string;
  toolName: string;
  arguments: Record<string, unknown>;
  status: string;
  createdAt: string;
  decidedAt: string | null;
  decidedBy: string | null;
  completedAt: string | null;
  error: string | null;
  decisionReason: string | null;
  approvalsReceived: number;
  requiredApprovals: number;
}

export interface PendingApprovalPage {
  items: ToolApprovalView[];
  nextCursor: string | null;
}

export interface ToolCallAuditView {
  runId: string;
  externalUserId: string;
  toolCallId: string;
  toolName: string;
  eventType: string;
  sequence: number;
  occurredAt: string;
}

export interface ToolCallAuditToolSummaryView {
  toolName: string;
  totalEvents: number;
  startedEvents: number;
  completedEvents: number;
  failedEvents: number;
}

export interface ToolCallAuditSummaryView {
  totalEvents: number;
  startedEvents: number;
  completedEvents: number;
  failedEvents: number;
  tools: ToolCallAuditToolSummaryView[];
}

export type ApprovalDecisionInput = {
  runId: string;
  approvalId: string;
  decision: 'approve' | 'reject';
  reason?: string;
};

export interface ApprovalVoteView {
  approverExternalUserId: string;
  decidedAt: string;
  reason: string | null;
}

export interface QuotaWindowLimit {
  limit: number;
  used: number;
  windowStart: string;
  windowEnd: string;
}

export interface QuotaCostLimit extends QuotaWindowLimit {
  currency: string;
}

export interface CurrentLimitsView {
  runStarts: QuotaWindowLimit;
  tokens: QuotaWindowLimit;
  cost: QuotaCostLimit;
}

export interface OAuthUserConnectionView {
  provider: string;
  connected: boolean;
  expiresAt: string | null;
  updatedAt: string | null;
}

export interface OAuthAuthorizationStartView {
  provider: string;
  authorizationUrl: string;
  state: string;
  expiresAt: string;
}

export interface AgentXEmbedClientOptions {
  /** Absolute http(s) URL; must omit URL userinfo, query, and fragment. Path prefixes are allowed. */
  baseUrl: string;
  /** Short-lived embed bearer token; must be non-blank and contain no CR/LF. */
  token: string;
  fetch?: typeof fetch;
}

export class AgentXEmbedClient {
  constructor(options: AgentXEmbedClientOptions);
  createSession(input?: {
    title?: string;
    context?: Record<string, unknown>;
    signal?: AbortSignal;
  }): Promise<SessionView>;
  getSession(sessionId: string, options?: { signal?: AbortSignal }): Promise<SessionView>;
  renameSession(
    sessionId: string,
    title: string,
    options?: { signal?: AbortSignal }
  ): Promise<SessionView>;
  listSessions(options?: {
    limit?: number;
    cursor?: string;
    title?: string;
    updatedAfter?: string;
    updatedBefore?: string;
    signal?: AbortSignal;
  }): Promise<{ items: SessionView[]; nextCursor: string | null }>;
  iterateSessions(options?: {
    title?: string;
    updatedAfter?: string;
    updatedBefore?: string;
    cursor?: string;
    pageSize?: number;
    signal?: AbortSignal;
  }): AsyncGenerator<SessionView, void, void>;
  listRuns(sessionId: string, options?: {
    limit?: number;
    cursor?: string;
    status?: RunView['status'];
    createdAfter?: string;
    createdBefore?: string;
    signal?: AbortSignal;
  }): Promise<{ items: RunView[]; nextCursor: string | null }>;
  iterateRuns(sessionId: string, options?: {
    status?: RunView['status'];
    createdAfter?: string;
    createdBefore?: string;
    cursor?: string;
    pageSize?: number;
    signal?: AbortSignal;
  }): AsyncGenerator<RunView, void, void>;
  listOwnedRuns(options?: {
    limit?: number;
    cursor?: string;
    status?: RunView['status'];
    createdAfter?: string;
    createdBefore?: string;
    signal?: AbortSignal;
  }): Promise<{ items: RunView[]; nextCursor: string | null }>;
  iterateOwnedRuns(options?: {
    status?: RunView['status'];
    createdAfter?: string;
    createdBefore?: string;
    cursor?: string;
    pageSize?: number;
    signal?: AbortSignal;
  }): AsyncGenerator<RunView, void, void>;
  startRun(
    sessionId: string,
    message: string,
    options?: { idempotencyKey?: string; signal?: AbortSignal }
  ): Promise<RunView>;
  getRun(runId: string, options?: { signal?: AbortSignal }): Promise<RunView>;
  cancelRun(runId: string, options?: { signal?: AbortSignal }): Promise<RunView>;
  listEvents(runId: string, options?: {
    after?: number;
    type?: string;
    limit?: number;
    signal?: AbortSignal;
  }): Promise<RunEvent[]>;
  listEventsPage(runId: string, options?: {
    after?: number;
    type?: string;
    limit?: number;
    signal?: AbortSignal;
  }): Promise<{ items: RunEvent[]; nextAfter: number | null }>;
  iterateEvents(runId: string, options?: {
    after?: number;
    type?: string;
    pageSize?: number;
    signal?: AbortSignal;
  }): AsyncGenerator<RunEvent, void, void>;
  listApprovals(runId: string, options?: {
    status?: 'pending' | 'approved' | 'rejected' | 'cancelled' | 'expired' | 'executed' | 'failed';
    toolName?: string;
    limit?: number;
    cursor?: string;
    signal?: AbortSignal;
  }): Promise<ToolApprovalView[]>;
  listApprovalsPage(runId: string, options?: {
    status?: 'pending' | 'approved' | 'rejected' | 'cancelled' | 'expired' | 'executed' | 'failed';
    toolName?: string;
    limit?: number;
    cursor?: string;
    signal?: AbortSignal;
  }): Promise<{ items: ToolApprovalView[]; nextCursor: string | null }>;
  getApproval(
    runId: string,
    approvalId: string,
    options?: { signal?: AbortSignal }
  ): Promise<ToolApprovalView>;
  iterateApprovals(runId: string, options?: {
    status?: 'pending' | 'approved' | 'rejected' | 'cancelled' | 'expired' | 'executed' | 'failed';
    toolName?: string;
    cursor?: string;
    pageSize?: number;
    signal?: AbortSignal;
  }): AsyncGenerator<ToolApprovalView, void, void>;
  listApprovalVotes(
    runId: string,
    approvalId: string,
    options?: { limit?: number; cursor?: string; signal?: AbortSignal }
  ): Promise<ApprovalVoteView[]>;
  listApprovalVotesPage(
    runId: string,
    approvalId: string,
    options?: { limit?: number; cursor?: string; signal?: AbortSignal }
  ): Promise<{ items: ApprovalVoteView[]; nextCursor: string | null }>;
  iterateApprovalVotes(
    runId: string,
    approvalId: string,
    options?: { cursor?: string; pageSize?: number; signal?: AbortSignal }
  ): AsyncGenerator<ApprovalVoteView, void, void>;
  getCurrentLimits(options?: { signal?: AbortSignal }): Promise<CurrentLimitsView>;
  listUserConnections(options?: { signal?: AbortSignal }): Promise<OAuthUserConnectionView[]>;
  startUserAuthorization(
    provider: string,
    options?: { signal?: AbortSignal }
  ): Promise<OAuthAuthorizationStartView>;
  completeUserAuthorization(
    provider: string,
    input: { state: string; code: string; signal?: AbortSignal }
  ): Promise<OAuthUserConnectionView>;
  revokeUserConnection(
    provider: string,
    options?: { signal?: AbortSignal }
  ): Promise<OAuthUserConnectionView>;
  listAuditToolCalls(options?: {
    limit?: number;
    runId?: string;
    externalUserId?: string;
    toolName?: string;
    eventType?: string;
    from?: string;
    to?: string;
    cursor?: string;
    signal?: AbortSignal;
  }): Promise<{ items: ToolCallAuditView[]; nextCursor: string | null }>;
  iterateAuditToolCalls(options?: {
    runId?: string;
    externalUserId?: string;
    toolName?: string;
    eventType?: string;
    from?: string;
    to?: string;
    cursor?: string;
    pageSize?: number;
    signal?: AbortSignal;
  }): AsyncGenerator<ToolCallAuditView, void, void>;
  summarizeAuditToolCalls(options?: {
    runId?: string;
    externalUserId?: string;
    toolName?: string;
    eventType?: string;
    from?: string;
    to?: string;
    signal?: AbortSignal;
  }): Promise<ToolCallAuditSummaryView>;
  exportAuditToolCalls(options?: {
    format?: 'csv' | 'jsonl';
    maxRows?: number;
    runId?: string;
    externalUserId?: string;
    toolName?: string;
    eventType?: string;
    from?: string;
    to?: string;
    cursor?: string;
    signal?: AbortSignal;
  }): Promise<{ text: string; contentType: string | null; nextCursor: string | null }>;
  deliverAuditToolCalls(options?: {
    runId?: string;
    externalUserId?: string;
    toolName?: string;
    eventType?: string;
    from?: string;
    to?: string;
    cursor?: string;
    signal?: AbortSignal;
  }): Promise<{ delivered: boolean; rows: number; nextCursor: string | null }>;
  listPendingApprovals(options?: {
    limit?: number;
    toolName?: string;
    externalUserId?: string;
    cursor?: string;
    signal?: AbortSignal;
  }): Promise<PendingApprovalPage>;
  iteratePendingApprovals(options?: {
    toolName?: string;
    externalUserId?: string;
    cursor?: string;
    pageSize?: number;
    signal?: AbortSignal;
  }): AsyncGenerator<ToolApprovalView, void, void>;
  approve(runId: string, approvalId: string, options?: { reason?: string; signal?: AbortSignal }): Promise<ToolApprovalView>;
  reject(runId: string, approvalId: string, options?: { reason?: string; signal?: AbortSignal }): Promise<ToolApprovalView>;
  decideBatch(
    decisions: ApprovalDecisionInput[],
    options?: { signal?: AbortSignal }
  ): Promise<unknown>;
  streamRun(
    runId: string,
    options?: { after?: number; signal?: AbortSignal; type?: string }
  ): AsyncGenerator<RunEvent, void, void>;
  /**
   * Polls until the run is terminal. `timeoutMs` also bounds a hanging getRun.
   * Without a caller signal the pending poll is aborted at the deadline.
   * With a caller signal, the exact same signal is passed to every getRun and
   * a timeout rejects with `wait_timeout` without aborting that caller signal.
   */
  waitForRun(
    runId: string,
    options?: { intervalMs?: number; timeoutMs?: number; signal?: AbortSignal }
  ): Promise<RunView>;
}
