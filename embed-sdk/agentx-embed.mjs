/**
 * Framework-neutral browser/host SDK for AgentX Platform's public HTTP API.
 *
 * The caller's backend issues a short-lived embed token with the admin key;
 * the browser only receives that embed token. Never ship the admin key to a
 * browser. Browser origins must be listed in agentx.cors.allowed-origins.
 */

const TERMINAL_STATUSES = new Set(['succeeded', 'failed', 'cancelled']);

export class AgentXEmbedError extends Error {
  constructor(message, { status = 0, code = null } = {}) {
    super(message);
    this.name = 'AgentXEmbedError';
    this.status = status;
    this.code = code;
  }
}

export class AgentXEmbedClient {
  /**
   * @param {object} options
   * @param {string} options.baseUrl http(s) base URL of the AgentX server
   * @param {string} options.token short-lived embed bearer token
   * @param {typeof fetch} [options.fetch] optional fetch implementation
   */
  constructor({ baseUrl, token, fetch: fetchImpl = globalThis.fetch } = {}) {
    if (!baseUrl) throw new TypeError('baseUrl is required');
    const parsed = new URL(baseUrl);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      throw new TypeError('baseUrl must be an absolute http(s) URL');
    }
    if (!token || typeof token !== 'string') {
      throw new TypeError('token is required');
    }
    if (typeof fetchImpl !== 'function') {
      throw new TypeError('fetch is required');
    }
    this.baseUrl = parsed.toString().replace(/\/+$/, '');
    this.token = token;
    // Keep the browser's window.fetch callable as a plain function when it
    // becomes a property of this client (Chrome rejects `this.fetch(...)`).
    this.fetch = (...args) => fetchImpl(...args);
  }

  authHeaders(extra = {}) {
    return {
      Accept: 'application/json',
      Authorization: `Bearer ${this.token}`,
      ...extra,
    };
  }

  async request(method, path, { body, headers = {}, signal } = {}) {
    const response = await this.requestWithMeta(method, path, { body, headers, signal });
    return response.body;
  }

  async requestWithMeta(method, path, { body, headers = {}, signal } = {}) {
    const init = {
      method,
      headers: this.authHeaders(headers),
      signal,
    };
    if (body !== undefined) {
      init.headers['Content-Type'] = 'application/json';
      init.body = JSON.stringify(body);
    }
    const response = await this.fetch(this.baseUrl + path, init);
    const text = await response.text();
    let parsed = null;
    if (text) {
      try {
        parsed = JSON.parse(text);
      } catch {
        parsed = null;
      }
    }
    if (!response.ok) {
      throw new AgentXEmbedError(
        parsed?.message || `AgentX request failed (HTTP ${response.status})`,
        { status: response.status, code: parsed?.code || null },
      );
    }
    if (text && parsed === null) {
      throw new AgentXEmbedError('AgentX returned a non-JSON response', {
        status: response.status,
      });
    }
    return { body: parsed, headers: response.headers, status: response.status };
  }

  createSession({ title, context } = {}) {
    const body = {};
    if (title !== undefined) body.title = title;
    if (context !== undefined) body.context = context;
    return this.request('POST', '/v1/sessions', { body });
  }

  getSession(sessionId) {
    return this.request('GET', `/v1/sessions/${encodeURIComponent(sessionId)}`);
  }

  /**
   * Renames an owned session. The server still validates ownership and the
   * title constraints; the SDK forwards the title unchanged in a JSON body.
   */
  renameSession(sessionId, title) {
    return this.request(
      'POST',
      `/v1/sessions/${encodeURIComponent(sessionId)}/rename`,
      { body: { title } },
    );
  }

  /**
   * Lists sessions owned by the embed token's exact tenant/workspace/agent/
   * externalUserId scope, with the server's opaque keyset next cursor.
   */
  async listSessions({ limit, cursor, title, updatedAfter, updatedBefore } = {}) {
    const query = new URLSearchParams();
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    if (title !== undefined && title !== null) query.set('title', title);
    if (updatedAfter !== undefined && updatedAfter !== null) {
      query.set('updatedAfter', updatedAfter);
    }
    if (updatedBefore !== undefined && updatedBefore !== null) {
      query.set('updatedBefore', updatedBefore);
    }
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta('GET', `/v1/sessions${suffix}`);
    return {
      items: body,
      nextCursor: headers.get('X-AgentX-Session-Next-Cursor'),
    };
  }

  async *iterateSessions({
    title, updatedAfter, updatedBefore, cursor, pageSize = 50,
  } = {}) {
    let next = cursor;
    for (;;) {
      const page = await this.listSessions({
        limit: pageSize,
        cursor: next,
        title,
        updatedAfter,
        updatedBefore,
      });
      for (const session of page.items) yield session;
      if (page.nextCursor === null) return;
      if (next !== undefined && next !== null && page.nextCursor === next) {
        throw new Error('Session pagination cursor did not advance');
      }
      next = page.nextCursor;
    }
  }

  /**
   * Lists one owned session's runs (newest first) with the opaque keyset
   * next cursor. The server still owns all session/run authorization.
   */
  async listRuns(sessionId, { limit, cursor, status, createdAfter, createdBefore } = {}) {
    const query = new URLSearchParams();
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    if (status !== undefined && status !== null) query.set('status', status);
    if (createdAfter !== undefined && createdAfter !== null) {
      query.set('createdAfter', createdAfter);
    }
    if (createdBefore !== undefined && createdBefore !== null) {
      query.set('createdBefore', createdBefore);
    }
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET',
      `/v1/sessions/${encodeURIComponent(sessionId)}/runs${suffix}`,
    );
    return {
      items: body,
      nextCursor: headers.get('X-AgentX-Run-Next-Cursor'),
    };
  }

  async *iterateRuns(sessionId, {
    status, createdAfter, createdBefore, cursor, pageSize = 50,
  } = {}) {
    let next = cursor;
    for (;;) {
      const page = await this.listRuns(sessionId, {
        limit: pageSize,
        cursor: next,
        status,
        createdAfter,
        createdBefore,
      });
      for (const run of page.items) yield run;
      if (page.nextCursor === null) return;
      if (next !== undefined && next !== null && page.nextCursor === next) {
        throw new Error('Run pagination cursor did not advance');
      }
      next = page.nextCursor;
    }
  }

  async listOwnedRuns({ limit, cursor, status, createdAfter, createdBefore } = {}) {
    const query = new URLSearchParams();
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    if (status !== undefined && status !== null) query.set('status', status);
    if (createdAfter !== undefined && createdAfter !== null) {
      query.set('createdAfter', createdAfter);
    }
    if (createdBefore !== undefined && createdBefore !== null) {
      query.set('createdBefore', createdBefore);
    }
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET',
      `/v1/runs${suffix}`,
    );
    return {
      items: body,
      nextCursor: headers.get('X-AgentX-Run-Next-Cursor'),
    };
  }

  async *iterateOwnedRuns({
    status, createdAfter, createdBefore, cursor, pageSize = 50,
  } = {}) {
    let next = cursor;
    for (;;) {
      const page = await this.listOwnedRuns({
        limit: pageSize,
        cursor: next,
        status,
        createdAfter,
        createdBefore,
      });
      for (const run of page.items) yield run;
      if (page.nextCursor === null) return;
      if (next !== undefined && next !== null && page.nextCursor === next) {
        throw new Error('Run pagination cursor did not advance');
      }
      next = page.nextCursor;
    }
  }

  startRun(sessionId, message, { idempotencyKey } = {}) {
    return this.request(
      'POST',
      `/v1/sessions/${encodeURIComponent(sessionId)}/runs`,
      {
        body: { message },
        headers: {
          'Idempotency-Key': idempotencyKey ?? defaultIdempotencyKey(),
        },
      },
    );
  }

  getRun(runId) {
    return this.request('GET', `/v1/runs/${encodeURIComponent(runId)}`);
  }

  cancelRun(runId) {
    return this.request('POST', `/v1/runs/${encodeURIComponent(runId)}/cancel`);
  }

  listEvents(runId, { after, type, limit } = {}) {
    const query = new URLSearchParams();
    if (after !== undefined && after !== null) query.set('after', String(after));
    if (type !== undefined && type !== null) query.set('type', type);
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    const suffix = query.size > 0 ? `?${query}` : '';
    return this.request(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/events${suffix}`,
    );
  }

  async listEventsPage(runId, { after, type, limit } = {}) {
    const query = new URLSearchParams();
    if (after !== undefined && after !== null) query.set('after', String(after));
    if (type !== undefined && type !== null) query.set('type', type);
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/events${suffix}`,
    );
    const rawNextAfter = headers.get('X-AgentX-Run-Event-Next-After');
    return {
      items: body,
      nextAfter: rawNextAfter == null ? null : Number(rawNextAfter),
    };
  }

  async *iterateEvents(runId, { after, type, pageSize = 100 } = {}) {
    let cursor = after;
    for (;;) {
      const page = await this.listEventsPage(runId, {
        after: cursor,
        type,
        limit: pageSize,
      });
      for (const event of page.items) yield event;
      if (page.nextAfter === null) return;
      if (cursor !== undefined && cursor !== null && page.nextAfter <= cursor) {
        throw new Error('Event pagination cursor did not advance');
      }
      cursor = page.nextAfter;
    }
  }

  listApprovals(runId, { status, toolName, limit, cursor } = {}) {
    const query = new URLSearchParams();
    if (status !== undefined && status !== null) query.set('status', status);
    if (toolName !== undefined && toolName !== null) query.set('toolName', toolName);
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    return this.request(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/approvals${suffix}`,
    );
  }

  async listApprovalsPage(runId, { status, toolName, limit, cursor } = {}) {
    const query = new URLSearchParams();
    if (status !== undefined && status !== null) query.set('status', status);
    if (toolName !== undefined && toolName !== null) query.set('toolName', toolName);
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/approvals${suffix}`,
    );
    return {
      items: body,
      nextCursor: headers.get('X-AgentX-Approval-Next-Cursor'),
    };
  }

  getApproval(runId, approvalId) {
    return this.request(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/approvals/${encodeURIComponent(approvalId)}`,
    );
  }

  async *iterateApprovals(runId, { status, toolName, cursor, pageSize = 100 } = {}) {
    let next = cursor;
    for (;;) {
      const page = await this.listApprovalsPage(runId, {
        status,
        toolName,
        limit: pageSize,
        cursor: next,
      });
      for (const approval of page.items) yield approval;
      if (page.nextCursor === null) return;
      if (next !== undefined && next !== null && page.nextCursor === next) {
        throw new Error('Approval pagination cursor did not advance');
      }
      next = page.nextCursor;
    }
  }

  listApprovalVotes(runId, approvalId, { limit, cursor } = {}) {
    const query = new URLSearchParams();
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    return this.request(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/approvals/${encodeURIComponent(approvalId)}/votes${suffix}`,
    );
  }

  async listApprovalVotesPage(runId, approvalId, { limit, cursor } = {}) {
    const query = new URLSearchParams();
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/approvals/${encodeURIComponent(approvalId)}/votes${suffix}`,
    );
    return {
      items: body,
      nextCursor: headers.get('X-AgentX-Approval-Vote-Next-Cursor'),
    };
  }

  async *iterateApprovalVotes(runId, approvalId, { cursor, pageSize = 100 } = {}) {
    let next = cursor;
    for (;;) {
      const page = await this.listApprovalVotesPage(runId, approvalId, {
        limit: pageSize,
        cursor: next,
      });
      for (const vote of page.items) yield vote;
      if (page.nextCursor === null) return;
      if (next !== undefined && next !== null && page.nextCursor === next) {
        throw new Error('Approval vote pagination cursor did not advance');
      }
      next = page.nextCursor;
    }
  }

  getCurrentLimits() {
    return this.request('GET', '/v1/limits/current');
  }

  listUserConnections() {
    return this.request('GET', '/v1/oauth/user-connections');
  }

  startUserAuthorization(provider) {
    return this.request(
      'POST',
      `/v1/oauth/user-connections/${encodeURIComponent(provider)}/authorize`,
    );
  }

  completeUserAuthorization(provider, { state, code } = {}) {
    return this.request(
      'POST',
      `/v1/oauth/user-connections/${encodeURIComponent(provider)}/complete`,
      { body: { state, code } },
    );
  }

  revokeUserConnection(provider) {
    return this.request(
      'POST',
      `/v1/oauth/user-connections/${encodeURIComponent(provider)}/revoke`,
    );
  }

  async listAuditToolCalls({
    limit, runId, externalUserId, toolName, eventType, from, to, cursor,
  } = {}) {
    const query = new URLSearchParams();
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (runId !== undefined && runId !== null) query.set('runId', runId);
    if (externalUserId !== undefined && externalUserId !== null) {
      query.set('externalUserId', externalUserId);
    }
    if (toolName !== undefined && toolName !== null) query.set('toolName', toolName);
    if (eventType !== undefined && eventType !== null) query.set('eventType', eventType);
    if (from !== undefined && from !== null) query.set('from', from);
    if (to !== undefined && to !== null) query.set('to', to);
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET', `/v1/audit/tool-calls${suffix}`);
    return {
      items: body,
      nextCursor: headers.get('X-AgentX-Audit-Next-Cursor'),
    };
  }

  async *iterateAuditToolCalls({
    runId, externalUserId, toolName, eventType, from, to, cursor, pageSize = 100,
  } = {}) {
    let next = cursor;
    for (;;) {
      const page = await this.listAuditToolCalls({
        limit: pageSize,
        runId,
        externalUserId,
        toolName,
        eventType,
        from,
        to,
        cursor: next,
      });
      for (const event of page.items) yield event;
      if (page.nextCursor === null) return;
      if (next !== undefined && next !== null && page.nextCursor === next) {
        throw new Error('Audit pagination cursor did not advance');
      }
      next = page.nextCursor;
    }
  }

  summarizeAuditToolCalls({
    runId, externalUserId, toolName, eventType, from, to,
  } = {}) {
    const query = new URLSearchParams();
    if (runId !== undefined && runId !== null) query.set('runId', runId);
    if (externalUserId !== undefined && externalUserId !== null) {
      query.set('externalUserId', externalUserId);
    }
    if (toolName !== undefined && toolName !== null) query.set('toolName', toolName);
    if (eventType !== undefined && eventType !== null) query.set('eventType', eventType);
    if (from !== undefined && from !== null) query.set('from', from);
    if (to !== undefined && to !== null) query.set('to', to);
    const suffix = query.size > 0 ? `?${query}` : '';
    return this.request('GET', `/v1/audit/tool-calls/summary${suffix}`);
  }

  /**
   * Reads the auditor-only CSV/JSONL metadata export as text instead of
   * forcing JSON parsing on its non-JSON success body.
   */
  async exportAuditToolCalls({
    format, maxRows, runId, externalUserId, toolName, eventType, from, to, cursor,
  } = {}) {
    const query = new URLSearchParams();
    if (format !== undefined && format !== null) query.set('format', format);
    if (maxRows !== undefined && maxRows !== null) query.set('maxRows', String(maxRows));
    if (runId !== undefined && runId !== null) query.set('runId', runId);
    if (externalUserId !== undefined && externalUserId !== null) {
      query.set('externalUserId', externalUserId);
    }
    if (toolName !== undefined && toolName !== null) query.set('toolName', toolName);
    if (eventType !== undefined && eventType !== null) query.set('eventType', eventType);
    if (from !== undefined && from !== null) query.set('from', from);
    if (to !== undefined && to !== null) query.set('to', to);
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    const response = await this.fetch(
      this.baseUrl + `/v1/audit/tool-calls/export${suffix}`,
      { method: 'GET', headers: this.authHeaders() },
    );
    const text = await response.text();
    if (!response.ok) {
      let parsed = null;
      if (text) {
        try { parsed = JSON.parse(text); } catch { parsed = null; }
      }
      throw new AgentXEmbedError(
        parsed?.message || `AgentX request failed (HTTP ${response.status})`,
        { status: response.status, code: parsed?.code || null },
      );
    }
    return {
      text,
      contentType: response.headers.get('Content-Type'),
      nextCursor: response.headers.get('X-AgentX-Audit-Next-Cursor'),
    };
  }

  async deliverAuditToolCalls({
    runId, externalUserId, toolName, eventType, from, to, cursor,
  } = {}) {
    const query = new URLSearchParams();
    if (runId !== undefined && runId !== null) query.set('runId', runId);
    if (externalUserId !== undefined && externalUserId !== null) {
      query.set('externalUserId', externalUserId);
    }
    if (toolName !== undefined && toolName !== null) query.set('toolName', toolName);
    if (eventType !== undefined && eventType !== null) query.set('eventType', eventType);
    if (from !== undefined && from !== null) query.set('from', from);
    if (to !== undefined && to !== null) query.set('to', to);
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'POST', `/v1/audit/tool-calls/deliver${suffix}`);
    return {
      delivered: body.delivered,
      rows: body.rows,
      nextCursor: headers.get('X-AgentX-Audit-Next-Cursor'),
    };
  }

  /**
   * Cross-run pending approvals visible to an approver embed token, including
   * the server's next cursor header. Only use a token whose host-issued roles
   * include approver.
   */
  async listPendingApprovals({ limit, toolName, externalUserId, cursor } = {}) {
    const query = new URLSearchParams();
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (toolName !== undefined && toolName !== null) query.set('toolName', toolName);
    if (externalUserId !== undefined && externalUserId !== null) {
      query.set('externalUserId', externalUserId);
    }
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET', `/v1/approvals/pending${suffix}`);
    return {
      items: body,
      nextCursor: headers.get('X-AgentX-Approval-Next-Cursor'),
    };
  }

  async *iteratePendingApprovals({
    toolName, externalUserId, cursor, pageSize = 50,
  } = {}) {
    let next = cursor;
    for (;;) {
      const page = await this.listPendingApprovals({
        limit: pageSize,
        toolName,
        externalUserId,
        cursor: next,
      });
      for (const approval of page.items) yield approval;
      if (page.nextCursor === null) return;
      if (next !== undefined && next !== null && page.nextCursor === next) {
        throw new Error('Approval pagination cursor did not advance');
      }
      next = page.nextCursor;
    }
  }

  approve(runId, approvalId, { reason } = {}) {
    return this.request(
      'POST',
      `/v1/runs/${encodeURIComponent(runId)}/approvals/${encodeURIComponent(approvalId)}/approve`,
      reason === undefined ? {} : { body: { reason } },
    );
  }

  reject(runId, approvalId, { reason } = {}) {
    return this.request(
      'POST',
      `/v1/runs/${encodeURIComponent(runId)}/approvals/${encodeURIComponent(approvalId)}/reject`,
      reason === undefined ? {} : { body: { reason } },
    );
  }

  decideBatch(decisions) {
    return this.request('POST', '/v1/approvals/batch-decide', {
      body: { decisions },
    });
  }

  /**
   * Async iterator over the run's SSE stream. The fetch-based implementation
   * supports the Authorization header (unlike EventSource). To resume after a
   * disconnect, call again with the last received event's `sequence` as
   * `after`; no automatic reconnect is attempted.
   *
   * @param {string} runId
   * @param {{after?: number, signal?: AbortSignal}} [options]
   */
async *streamRun(runId, { after = 0, signal, type } = {}) {
    let url = `${this.baseUrl}/v1/runs/${encodeURIComponent(runId)}/events/stream`
      + `?after=${encodeURIComponent(after)}`;
    if (type !== undefined && type !== null) {
      url += `&type=${encodeURIComponent(type)}`;
    }
    const response = await this.fetch(url, {
      headers: this.authHeaders({ Accept: 'text/event-stream' }),
      signal,
    });
    if (!response.ok) {
      const text = await response.text();
      let parsed = null;
      try {
        parsed = text ? JSON.parse(text) : null;
      } catch {
        parsed = null;
      }
      throw new AgentXEmbedError(
        parsed?.message || `AgentX stream failed (HTTP ${response.status})`,
        { status: response.status, code: parsed?.code || null },
      );
    }
    if (!response.body) {
      throw new AgentXEmbedError('AgentX stream response has no body', {
        status: response.status,
      });
    }

    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = '';
    let data = [];
    try {
      while (true) {
        const { value, done } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        let newline;
        while ((newline = buffer.indexOf('\n')) >= 0) {
          let line = buffer.slice(0, newline);
          buffer = buffer.slice(newline + 1);
          if (line.endsWith('\r')) line = line.slice(0, -1);
          if (line === '') {
            if (data.length > 0) {
              const payload = data.join('\n');
              data = [];
              let event;
              try {
                event = JSON.parse(payload);
              } catch {
                throw new AgentXEmbedError('AgentX stream sent invalid JSON');
              }
              yield event;
            }
            continue;
          }
          if (line.startsWith(':')) continue;
          const colon = line.indexOf(':');
          const field = colon < 0 ? line : line.slice(0, colon);
          let fieldValue = colon < 0 ? '' : line.slice(colon + 1);
          if (fieldValue.startsWith(' ')) fieldValue = fieldValue.slice(1);
          if (field === 'data') data.push(fieldValue);
        }
      }
    } finally {
      try {
        await reader.cancel();
      } catch {
        // The stream may already be closed; releasing the lock is still required.
      }
      reader.releaseLock();
    }
  }

  /**
   * Polls GET /v1/runs/{runId} until the run reaches a terminal status.
   */
  async waitForRun(runId, { intervalMs = 250, timeoutMs = 120_000, signal } = {}) {
    if (!(intervalMs > 0) || !(timeoutMs > 0)) {
      throw new TypeError('intervalMs and timeoutMs must be positive');
    }
    const deadline = Date.now() + timeoutMs;
    while (true) {
      const run = await this.getRun(runId);
      if (TERMINAL_STATUSES.has(run?.status)) return run;
      if (Date.now() >= deadline) {
        throw new AgentXEmbedError('AgentX run wait timed out', { code: 'wait_timeout' });
      }
      await delay(Math.min(intervalMs, deadline - Date.now()), signal);
    }
  }
}

function defaultIdempotencyKey() {
  const cryptoApi = globalThis.crypto;
  if (cryptoApi && typeof cryptoApi.randomUUID === 'function') {
    return cryptoApi.randomUUID();
  }
  return `agentx-${Date.now()}-${Math.random().toString(16).slice(2)}`;
}

function delay(milliseconds, signal) {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(signal.reason ?? new DOMException('Aborted', 'AbortError'));
      return;
    }
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', onAbort);
      resolve();
    }, milliseconds);
    const onAbort = () => {
      clearTimeout(timer);
      reject(signal.reason ?? new DOMException('Aborted', 'AbortError'));
    };
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}
