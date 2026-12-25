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

export interface RunView {
  runId: string;
  sessionId: string;
  status: 'queued' | 'running' | 'succeeded' | 'failed' | 'cancelled';
  reply: string | null;
  error: string | null;
  [key: string]: unknown;
}

export interface RunEvent {
  sequence: number;
  type: string;
  [key: string]: unknown;
}

export interface AgentXEmbedClientOptions {
  baseUrl: string;
  token: string;
  fetch?: typeof fetch;
}

export class AgentXEmbedClient {
  constructor(options: AgentXEmbedClientOptions);
  createSession(input?: {
    title?: string;
    context?: Record<string, unknown>;
  }): Promise<SessionView>;
  getSession(sessionId: string): Promise<SessionView>;
  startRun(
    sessionId: string,
    message: string,
    options?: { idempotencyKey?: string }
  ): Promise<RunView>;
  getRun(runId: string): Promise<RunView>;
  cancelRun(runId: string): Promise<RunView>;
  listEvents(runId: string): Promise<RunEvent[]>;
  streamRun(
    runId: string,
    options?: { after?: number; signal?: AbortSignal }
  ): AsyncGenerator<RunEvent, void, void>;
  waitForRun(
    runId: string,
    options?: { intervalMs?: number; timeoutMs?: number; signal?: AbortSignal }
  ): Promise<RunView>;
}
