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

async function* iterateCursorPages(loadPage, cursor, stalledMessage, signal) {
  const seenCursors = new Set();
  let next = cursor;
  if (next !== undefined && next !== null) seenCursors.add(next);
  for (;;) {
    signal?.throwIfAborted();
    const page = await loadPage(next);
    for (const item of page.items) yield item;
    if (page.nextCursor === null) return;
    if (typeof page.nextCursor !== 'string' || page.nextCursor.length === 0) {
      throw new Error(stalledMessage);
    }
    if (seenCursors.has(page.nextCursor)) throw new Error(stalledMessage);
    seenCursors.add(page.nextCursor);
    next = page.nextCursor;
  }
}

function nextCursorFromHeaders(headers, name, stalledMessage) {
  const value = headers.get(name);
  if (value === null) return null;
  if (value.length === 0) throw new Error(stalledMessage);
  return value;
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
    const authority = parsed.href.slice(parsed.protocol.length + 2).split('/', 1)[0];
    if (parsed.username || authority.includes('@')) {
      throw new TypeError('baseUrl must not include credentials');
    }
    if (parsed.search || parsed.hash) {
      throw new TypeError('baseUrl must not include a query or fragment');
    }
    if (!token || typeof token !== 'string' || token.trim().length === 0) {
      throw new TypeError('token is required');
    }
    if (token.includes('\r') || token.includes('\n')) {
      throw new TypeError('token must not contain line breaks');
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
      cache: 'no-store',
      redirect: 'error',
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

  createSession({ title, context, signal } = {}) {
    const body = {};
    if (title !== undefined) body.title = title;
    if (context !== undefined) body.context = context;
    return this.request('POST', '/v1/sessions', { body, signal });
  }

  getSession(sessionId, { signal } = {}) {
    return this.request(
      'GET',
      `/v1/sessions/${encodeURIComponent(sessionId)}`,
      { signal },
    );
  }

  /**
   * Renames an owned session. The server still validates ownership and the
   * title constraints; the SDK forwards the title unchanged in a JSON body.
   */
  renameSession(sessionId, title, { signal } = {}) {
    return this.request(
      'POST',
      `/v1/sessions/${encodeURIComponent(sessionId)}/rename`,
      { body: { title }, signal },
    );
  }

  /**
   * Lists sessions owned by the embed token's exact tenant/workspace/agent/
   * externalUserId scope, with the server's opaque keyset next cursor.
   */
  async listSessions({ limit, cursor, title, updatedAfter, updatedBefore, signal } = {}) {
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
    const { body, headers } = await this.requestWithMeta(
      'GET', `/v1/sessions${suffix}`, { signal });
    return {
      items: body,
      nextCursor: nextCursorFromHeaders(
        headers, 'X-AgentX-Session-Next-Cursor',
        'Session pagination cursor did not advance',
      ),
    };
  }

  async *iterateSessions({
    title, updatedAfter, updatedBefore, cursor, pageSize = 50, signal,
  } = {}) {
    yield* iterateCursorPages(
      (next) => this.listSessions({
        limit: pageSize,
        cursor: next,
        title,
        updatedAfter,
        updatedBefore,
        signal,
      }),
      cursor,
      'Session pagination cursor did not advance',
      signal,
    );
  }

  /**
   * Lists one owned session's runs (newest first) with the opaque keyset
   * next cursor. The server still owns all session/run authorization.
   */
  async listRuns(sessionId, {
    limit, cursor, status, createdAfter, createdBefore, signal,
  } = {}) {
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
      { signal },
    );
    return {
      items: body,
      nextCursor: nextCursorFromHeaders(
        headers, 'X-AgentX-Run-Next-Cursor',
        'Run pagination cursor did not advance',
      ),
    };
  }

  async *iterateRuns(sessionId, {
    status, createdAfter, createdBefore, cursor, pageSize = 50, signal,
  } = {}) {
    yield* iterateCursorPages(
      (next) => this.listRuns(sessionId, {
        limit: pageSize,
        cursor: next,
        status,
        createdAfter,
        createdBefore,
        signal,
      }),
      cursor,
      'Run pagination cursor did not advance',
      signal,
    );
  }

  async listOwnedRuns({
    limit, cursor, status, createdAfter, createdBefore, signal,
  } = {}) {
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
      { signal },
    );
    return {
      items: body,
      nextCursor: nextCursorFromHeaders(
        headers, 'X-AgentX-Run-Next-Cursor',
        'Run pagination cursor did not advance',
      ),
    };
  }

  async *iterateOwnedRuns({
    status, createdAfter, createdBefore, cursor, pageSize = 50, signal,
  } = {}) {
    yield* iterateCursorPages(
      (next) => this.listOwnedRuns({
        limit: pageSize,
        cursor: next,
        status,
        createdAfter,
        createdBefore,
        signal,
      }),
      cursor,
      'Run pagination cursor did not advance',
      signal,
    );
  }

  startRun(sessionId, message, { idempotencyKey, signal } = {}) {
    return this.request(
      'POST',
      `/v1/sessions/${encodeURIComponent(sessionId)}/runs`,
      {
        body: { message },
        headers: {
          'Idempotency-Key': idempotencyKey ?? defaultIdempotencyKey(),
        },
        signal,
      },
    );
  }

  getRun(runId, { signal } = {}) {
    return this.request('GET', `/v1/runs/${encodeURIComponent(runId)}`, { signal });
  }

  cancelRun(runId, { signal } = {}) {
    return this.request(
      'POST',
      `/v1/runs/${encodeURIComponent(runId)}/cancel`,
      { signal },
    );
  }

  listEvents(runId, { after, type, limit, signal } = {}) {
    const query = new URLSearchParams();
    if (after !== undefined && after !== null) query.set('after', String(after));
    if (type !== undefined && type !== null) query.set('type', type);
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    const suffix = query.size > 0 ? `?${query}` : '';
    return this.request(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/events${suffix}`,
      { signal },
    );
  }

  async listEventsPage(runId, { after, type, limit, signal } = {}) {
    const query = new URLSearchParams();
    if (after !== undefined && after !== null) query.set('after', String(after));
    if (type !== undefined && type !== null) query.set('type', type);
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/events${suffix}`,
      { signal },
    );
    const rawNextAfter = headers.get('X-AgentX-Run-Event-Next-After');
    const nextAfter = rawNextAfter == null ? null
      : (/^\d+$/.test(rawNextAfter) ? Number(rawNextAfter) : NaN);
    if (nextAfter !== null
        && (!Number.isSafeInteger(nextAfter) || nextAfter < 0)) {
      throw new Error('Event pagination cursor did not advance');
    }
    return {
      items: body,
      nextAfter,
    };
  }

  async *iterateEvents(runId, { after, type, pageSize = 100, signal } = {}) {
    let cursor = after;
    for (;;) {
      signal?.throwIfAborted();
      const page = await this.listEventsPage(runId, {
        after: cursor,
        type,
        limit: pageSize,
        signal,
      });
      for (const event of page.items) yield event;
      if (page.nextAfter === null) return;
      if (cursor !== undefined && cursor !== null && page.nextAfter <= cursor) {
        throw new Error('Event pagination cursor did not advance');
      }
      cursor = page.nextAfter;
    }
  }

  listApprovals(runId, { status, toolName, limit, cursor, signal } = {}) {
    const query = new URLSearchParams();
    if (status !== undefined && status !== null) query.set('status', status);
    if (toolName !== undefined && toolName !== null) query.set('toolName', toolName);
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    return this.request(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/approvals${suffix}`,
      { signal },
    );
  }

  async listApprovalsPage(runId, { status, toolName, limit, cursor, signal } = {}) {
    const query = new URLSearchParams();
    if (status !== undefined && status !== null) query.set('status', status);
    if (toolName !== undefined && toolName !== null) query.set('toolName', toolName);
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/approvals${suffix}`,
      { signal },
    );
    return {
      items: body,
      nextCursor: nextCursorFromHeaders(
        headers, 'X-AgentX-Approval-Next-Cursor',
        'Approval pagination cursor did not advance',
      ),
    };
  }

  getApproval(runId, approvalId, { signal } = {}) {
    return this.request(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/approvals/${encodeURIComponent(approvalId)}`,
      { signal },
    );
  }

  async *iterateApprovals(runId, {
    status, toolName, cursor, pageSize = 100, signal,
  } = {}) {
    yield* iterateCursorPages(
      (next) => this.listApprovalsPage(runId, {
        status,
        toolName,
        limit: pageSize,
        cursor: next,
        signal,
      }),
      cursor,
      'Approval pagination cursor did not advance',
      signal,
    );
  }

  listApprovalVotes(runId, approvalId, { limit, cursor, signal } = {}) {
    const query = new URLSearchParams();
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    return this.request(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/approvals/${encodeURIComponent(approvalId)}/votes${suffix}`,
      { signal },
    );
  }

  async listApprovalVotesPage(runId, approvalId, { limit, cursor, signal } = {}) {
    const query = new URLSearchParams();
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET',
      `/v1/runs/${encodeURIComponent(runId)}/approvals/${encodeURIComponent(approvalId)}/votes${suffix}`,
      { signal },
    );
    return {
      items: body,
      nextCursor: nextCursorFromHeaders(
        headers, 'X-AgentX-Approval-Vote-Next-Cursor',
        'Approval vote pagination cursor did not advance',
      ),
    };
  }

  async *iterateApprovalVotes(runId, approvalId, {
    cursor, pageSize = 100, signal,
  } = {}) {
    yield* iterateCursorPages(
      (next) => this.listApprovalVotesPage(runId, approvalId, {
        limit: pageSize,
        cursor: next,
        signal,
      }),
      cursor,
      'Approval vote pagination cursor did not advance',
      signal,
    );
  }

  getCurrentLimits({ signal } = {}) {
    return this.request('GET', '/v1/limits/current', { signal });
  }

  listUserConnections({ signal } = {}) {
    return this.request('GET', '/v1/oauth/user-connections', { signal });
  }

  startUserAuthorization(provider, { signal } = {}) {
    return this.request(
      'POST',
      `/v1/oauth/user-connections/${encodeURIComponent(provider)}/authorize`,
      { signal },
    );
  }

  completeUserAuthorization(provider, { state, code, signal } = {}) {
    return this.request(
      'POST',
      `/v1/oauth/user-connections/${encodeURIComponent(provider)}/complete`,
      { body: { state, code }, signal },
    );
  }

  revokeUserConnection(provider, { signal } = {}) {
    return this.request(
      'POST',
      `/v1/oauth/user-connections/${encodeURIComponent(provider)}/revoke`,
      { signal },
    );
  }

  async listAuditToolCalls({
    limit, runId, externalUserId, toolName, eventType, from, to, cursor, signal,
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
      'GET', `/v1/audit/tool-calls${suffix}`, { signal });
    return {
      items: body,
      nextCursor: nextCursorFromHeaders(
        headers, 'X-AgentX-Audit-Next-Cursor',
        'Audit pagination cursor did not advance',
      ),
    };
  }

  async *iterateAuditToolCalls({
    runId, externalUserId, toolName, eventType, from, to, cursor, pageSize = 100, signal,
  } = {}) {
    yield* iterateCursorPages(
      (next) => this.listAuditToolCalls({
        limit: pageSize,
        runId,
        externalUserId,
        toolName,
        eventType,
        from,
        to,
        cursor: next,
        signal,
      }),
      cursor,
      'Audit pagination cursor did not advance',
      signal,
    );
  }

  summarizeAuditToolCalls({
    runId, externalUserId, toolName, eventType, from, to, signal,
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
    return this.request('GET', `/v1/audit/tool-calls/summary${suffix}`, { signal });
  }

  /**
   * Reads the auditor-only CSV/JSONL metadata export as text instead of
   * forcing JSON parsing on its non-JSON success body.
   */
  async exportAuditToolCalls({
    format, maxRows, runId, externalUserId, toolName, eventType, from, to, cursor, signal,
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
      { method: 'GET', headers: this.authHeaders(), signal },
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
      nextCursor: nextCursorFromHeaders(
        response.headers, 'X-AgentX-Audit-Next-Cursor',
        'Audit pagination cursor did not advance',
      ),
    };
  }

  async deliverAuditToolCalls({
    runId, externalUserId, toolName, eventType, from, to, cursor, signal,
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
      'POST', `/v1/audit/tool-calls/deliver${suffix}`, { signal });
    return {
      delivered: body.delivered,
      rows: body.rows,
      nextCursor: nextCursorFromHeaders(
        headers, 'X-AgentX-Audit-Next-Cursor',
        'Audit pagination cursor did not advance',
      ),
    };
  }

  /**
   * Cross-run pending approvals visible to an approver embed token, including
   * the server's next cursor header. Only use a token whose host-issued roles
   * include approver.
   */
  async listPendingApprovals({
    limit, toolName, externalUserId, cursor, signal,
  } = {}) {
    const query = new URLSearchParams();
    if (limit !== undefined && limit !== null) query.set('limit', String(limit));
    if (toolName !== undefined && toolName !== null) query.set('toolName', toolName);
    if (externalUserId !== undefined && externalUserId !== null) {
      query.set('externalUserId', externalUserId);
    }
    if (cursor !== undefined && cursor !== null) query.set('cursor', cursor);
    const suffix = query.size > 0 ? `?${query}` : '';
    const { body, headers } = await this.requestWithMeta(
      'GET', `/v1/approvals/pending${suffix}`, { signal });
    return {
      items: body,
      nextCursor: nextCursorFromHeaders(
        headers, 'X-AgentX-Approval-Next-Cursor',
        'Approval pagination cursor did not advance',
      ),
    };
  }

  async *iteratePendingApprovals({
    toolName, externalUserId, cursor, pageSize = 50, signal,
  } = {}) {
    yield* iterateCursorPages(
      (next) => this.listPendingApprovals({
        limit: pageSize,
        toolName,
        externalUserId,
        cursor: next,
        signal,
      }),
      cursor,
      'Approval pagination cursor did not advance',
      signal,
    );
  }

  approve(runId, approvalId, { reason, signal } = {}) {
    return this.request(
      'POST',
      `/v1/runs/${encodeURIComponent(runId)}/approvals/${encodeURIComponent(approvalId)}/approve`,
      reason === undefined ? { signal } : { body: { reason }, signal },
    );
  }

  reject(runId, approvalId, { reason, signal } = {}) {
    return this.request(
      'POST',
      `/v1/runs/${encodeURIComponent(runId)}/approvals/${encodeURIComponent(approvalId)}/reject`,
      reason === undefined ? { signal } : { body: { reason }, signal },
    );
  }

  decideBatch(decisions, { signal } = {}) {
    return this.request(
      'POST',
      '/v1/approvals/batch-decide',
      { body: { decisions }, signal },
    );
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
      cache: 'no-store',
      redirect: 'error',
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
    const contentType = (response.headers.get('Content-Type') || '')
      .split(';', 1)[0].trim().toLowerCase();
    if (contentType !== 'text/event-stream') {
      await response.body.cancel().catch(() => {});
      throw new AgentXEmbedError('AgentX stream did not return text/event-stream', {
        status: response.status,
      });
    }

    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = '';
    let data = [];
    let eventType = '';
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
            const namedEvent = eventType;
            eventType = '';
            if (data.length > 0) {
              const payload = data.join('\n');
              data = [];
              if (namedEvent && namedEvent !== 'message') continue;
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
          if (field === 'event') eventType = fieldValue;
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
      const remaining = deadline - Date.now();
      if (remaining <= 0) {
        throw new AgentXEmbedError('AgentX run wait timed out', { code: 'wait_timeout' });
      }
      const timeoutError = new AgentXEmbedError(
        'AgentX run wait timed out', { code: 'wait_timeout' });
      let run;
      if (signal) {
        // Preserve the caller's exact signal for every request. A timeout is
        // only a local wait deadline here and must not abort that signal.
        let timer = null;
        const timeout = Number.isFinite(remaining)
          ? new Promise((_, reject) => {
              timer = setTimeout(() => reject(timeoutError), remaining);
            })
          : null;
        try {
          run = await (timeout
            ? Promise.race([this.getRun(runId, { signal }), timeout])
            : this.getRun(runId, { signal }));
        } finally {
          if (timer !== null) clearTimeout(timer);
        }
      } else {
        const controller = new AbortController();
        let timedOut = false;
        const timer = Number.isFinite(remaining)
          ? setTimeout(() => {
              timedOut = true;
              controller.abort();
            }, remaining)
          : null;
        try {
          run = await this.getRun(runId, { signal: controller.signal });
        } catch (error) {
          if (timedOut) throw timeoutError;
          throw error;
        } finally {
          if (timer !== null) clearTimeout(timer);
        }
      }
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
