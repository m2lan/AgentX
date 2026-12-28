import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { AgentXEmbedClient, AgentXEmbedError } from '../agentx-embed.mjs';

async function withServer(handler, run) {
  const server = http.createServer(handler);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const address = server.address();
  try {
    await run(`http://127.0.0.1:${address.port}`);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
}

async function readBody(request) {
  const chunks = [];
  for await (const chunk of request) chunks.push(chunk);
  return Buffer.concat(chunks).toString('utf8');
}

function json(response, status, body) {
  response.writeHead(status, { 'Content-Type': 'application/json' });
  response.end(JSON.stringify(body));
}

test('createSession/startRun send bearer token, JSON and idempotency key', async () => {
  assert.throws(() => new AgentXEmbedClient({
    baseUrl: 'https://user:pw@agentx.example', token: 'embed-token',
  }), /baseUrl must not include credentials/);
  assert.throws(() => new AgentXEmbedClient({
    baseUrl: 'https://:pw@agentx.example', token: 'embed-token',
  }), /baseUrl must not include credentials/);
  assert.throws(() => new AgentXEmbedClient({
    baseUrl: 'https://agentx.example/?tenant=other', token: 'embed-token',
  }), /baseUrl must not include a query or fragment/);
  assert.throws(() => new AgentXEmbedClient({
    baseUrl: 'https://agentx.example/#fragment', token: 'embed-token',
  }), /baseUrl must not include a query or fragment/);
  assert.throws(() => new AgentXEmbedClient({
    baseUrl: 'https://agentx.example', token: '   ',
  }), /token is required/);
  assert.throws(() => new AgentXEmbedClient({
    baseUrl: 'https://agentx.example', token: 'abc\ndef',
  }), /token must not contain line breaks/);
  let policyInit = null;
  const policyClient = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async (_url, init) => {
      policyInit = init;
      return new Response('[]', {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    },
  });
  assert.deepEqual(await policyClient.listSessions(), { items: [], nextCursor: null });
  assert.equal(policyInit.cache, 'no-store');
  assert.equal(policyInit.redirect, 'error');
  let redirectedTargetHit = false;
  await withServer((request, response) => {
    if (request.url === '/v1/sessions') {
      response.writeHead(302, { Location: '/redirected-target' });
      response.end();
      return;
    }
    redirectedTargetHit = true;
    json(response, 200, []);
  }, async (baseUrl) => {
    const redirectClient = new AgentXEmbedClient({ baseUrl, token: 'embed-token' });
    await assert.rejects(() => redirectClient.listSessions());
  });
  assert.equal(redirectedTargetHit, false);
  const seen = [];
  await withServer(async (request, response) => {
    const url = new URL(request.url, 'http://localhost');
    const body = await readBody(request);
    seen.push({
      method: request.method,
      path: url.pathname,
      authorization: request.headers.authorization,
      accept: request.headers.accept,
      contentType: request.headers['content-type'],
      idempotencyKey: request.headers['idempotency-key'],
      body,
    });
    if (url.pathname === '/v1/sessions') {
      json(response, 200, { sessionId: 'sess_1', title: 'demo' });
    } else if (url.pathname === '/v1/sessions/sess_1/rename') {
      json(response, 200, { sessionId: 'sess_1', title: 'renamed' });
    } else {
      json(response, 202, { runId: 'run_1', sessionId: 'sess_1', status: 'queued' });
    }
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({ baseUrl: baseUrl + '/', token: 'embed-token' });
    const session = await client.createSession({ title: 'demo', context: { page: 1 } });
    assert.equal(session.sessionId, 'sess_1');
    const run = await client.startRun('sess_1', 'hello', { idempotencyKey: 'key-1' });
    assert.equal(run.runId, 'run_1');
    const renamed = await client.renameSession('sess_1', '  New title  ');
    assert.equal(renamed.title, 'renamed');

    assert.equal(seen.length, 3);
    assert.equal(seen[0].method, 'POST');
    assert.equal(seen[0].path, '/v1/sessions');
    assert.equal(seen[0].authorization, 'Bearer embed-token');
    assert.equal(seen[0].accept, 'application/json');
    assert.equal(seen[0].contentType, 'application/json');
    assert.deepEqual(JSON.parse(seen[0].body), {
      title: 'demo',
      context: { page: 1 },
    });
    assert.equal(seen[1].path, '/v1/sessions/sess_1/runs');
    assert.equal(seen[1].idempotencyKey, 'key-1');
    assert.deepEqual(JSON.parse(seen[1].body), { message: 'hello' });
    assert.equal(seen[2].method, 'POST');
    assert.equal(seen[2].path, '/v1/sessions/sess_1/rename');
    assert.equal(seen[2].authorization, 'Bearer embed-token');
    assert.equal(seen[2].contentType, 'application/json');
    assert.deepEqual(JSON.parse(seen[2].body), { title: '  New title  ' });
  });
});

test('request surfaces structured safe errors and rejects non-JSON success', async () => {
  await withServer((request, response) => {
    if (request.url === '/v1/sessions/sess_1') {
      response.writeHead(200, { 'Content-Type': 'text/plain' });
      response.end('not-json');
      return;
    }
    json(response, 429, { code: 'too_many_requests', message: 'Run token quota exceeded' });
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({ baseUrl, token: 'embed-token' });
    await assert.rejects(
      client.getSession('sess_1'),
      (error) => error instanceof AgentXEmbedError
        && error.status === 200
        && /non-JSON/.test(error.message),
    );
    await assert.rejects(
      client.getRun('run_1'),
      (error) => error instanceof AgentXEmbedError
        && error.status === 429
        && error.code === 'too_many_requests'
        && error.message === 'Run token quota exceeded',
    );
  });
});

test('listSessions sends optional query and unwraps the next cursor header', async () => {
  const seen = [];
  await withServer((request, response) => {
    const url = new URL(request.url, 'http://localhost');
    seen.push({
      method: request.method,
      path: url.pathname,
      search: url.search,
      authorization: request.headers.authorization,
    });
    if (url.searchParams.get('cursor') === 'next/with space') {
      response.writeHead(200, {
        'Content-Type': 'application/json',
        'X-AgentX-Session-Next-Cursor': 'next-cursor',
      });
      response.end(JSON.stringify([
        { sessionId: 'sess_2', title: 'Second page' },
      ]));
    } else {
      json(response, 200, [{ sessionId: 'sess_1', title: 'First page' }]);
    }
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({
      baseUrl: baseUrl + '/',
      token: 'embed-token',
    });
    const first = await client.listSessions({
      limit: 25,
      title: 'First report',
      updatedAfter: '2026-12-01T00:00:00Z',
      updatedBefore: '2026-12-31T00:00:00Z',
    });
    assert.deepEqual(first.items.map((item) => item.sessionId), ['sess_1']);
    assert.equal(first.nextCursor, null);

    const second = await client.listSessions({
      limit: 1,
      cursor: 'next/with space',
      title: 'page two',
    });
    assert.deepEqual(second.items.map((item) => item.sessionId), ['sess_2']);
    assert.equal(second.nextCursor, 'next-cursor');
    assert.equal(seen.length, 2);
    assert.equal(seen[0].method, 'GET');
    assert.equal(seen[0].path, '/v1/sessions');
    assert.equal(seen[0].search,
      '?limit=25&title=First+report&updatedAfter=2026-12-01T00%3A00%3A00Z&updatedBefore=2026-12-31T00%3A00%3A00Z');
    assert.equal(seen[0].authorization, 'Bearer embed-token');
    assert.equal(seen[1].path, '/v1/sessions');
    assert.equal(seen[1].search, '?limit=1&cursor=next%2Fwith+space&title=page+two');
  });
});

test('listRuns sends optional query and unwraps the run cursor header', async () => {
  const seen = [];
  await withServer((request, response) => {
    const url = new URL(request.url, 'http://localhost');
    seen.push({
      method: request.method,
      path: url.pathname,
      search: url.search,
      authorization: request.headers.authorization,
    });
    if (url.searchParams.get('cursor') === 'next/with space') {
      response.writeHead(200, {
        'Content-Type': 'application/json',
        'X-AgentX-Run-Next-Cursor': 'run-next',
      });
      response.end(JSON.stringify([
        { runId: 'run_2', sessionId: 'sess_1', status: 'succeeded' },
      ]));
    } else {
      json(response, 200, [
        { runId: 'run_1', sessionId: 'sess_1', status: 'running' },
      ]);
    }
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({
      baseUrl: baseUrl + '/',
      token: 'embed-token',
    });
    const first = await client.listRuns('sess_1', {
      limit: 25,
      status: 'failed',
      createdAfter: '2026-12-01T00:00:00Z',
      createdBefore: '2026-12-31T00:00:00Z',
    });
    assert.deepEqual(first.items.map((item) => item.runId), ['run_1']);
    assert.equal(first.nextCursor, null);

    const second = await client.listRuns('sess_1', {
      limit: 1,
      cursor: 'next/with space',
      status: 'succeeded',
    });
    assert.deepEqual(second.items.map((item) => item.runId), ['run_2']);
    assert.equal(second.nextCursor, 'run-next');
    const owned = await client.listOwnedRuns({
      limit: 10,
      status: 'succeeded',
      createdAfter: '2026-12-01T00:00:00Z',
      createdBefore: '2026-12-31T00:00:00Z',
    });
    assert.deepEqual(owned.items.map((item) => item.runId), ['run_1']);
    assert.equal(owned.nextCursor, null);
    assert.equal(seen.length, 3);
    assert.equal(seen[0].method, 'GET');
    assert.equal(seen[0].path, '/v1/sessions/sess_1/runs');
    assert.equal(seen[0].search,
      '?limit=25&status=failed&createdAfter=2026-12-01T00%3A00%3A00Z&createdBefore=2026-12-31T00%3A00%3A00Z');
    assert.equal(seen[0].authorization, 'Bearer embed-token');
    assert.equal(seen[1].path, '/v1/sessions/sess_1/runs');
    assert.equal(seen[1].search, '?limit=1&cursor=next%2Fwith+space&status=succeeded');
    assert.equal(seen[2].method, 'GET');
    assert.equal(seen[2].path, '/v1/runs');
    assert.equal(seen[2].search,
      '?limit=10&status=succeeded&createdAfter=2026-12-01T00%3A00%3A00Z&createdBefore=2026-12-31T00%3A00%3A00Z');
    assert.equal(seen[2].authorization, 'Bearer embed-token');
  });
});

test('session and run iterators auto-paginate with filters and bearer auth', async () => {
  const seen = [];
  await withServer((request, response) => {
    const url = new URL(request.url, 'http://localhost');
    seen.push({
      path: url.pathname,
      search: url.search,
      authorization: request.headers.authorization,
    });
    const limit = url.searchParams.get('limit');
    const cursor = url.searchParams.get('cursor');
    if (url.pathname === '/v1/sessions') {
      if (cursor === 'session_next') {
        json(response, 200, [{ sessionId: 'sess_3' }]);
      } else if (limit === '2') {
        response.writeHead(200, {
          'Content-Type': 'application/json',
          'X-AgentX-Session-Next-Cursor': 'session_next',
        });
        response.end(JSON.stringify([
          { sessionId: 'sess_1' }, { sessionId: 'sess_2' },
        ]));
      } else {
        json(response, 200, [{ sessionId: 'sess_1' }]);
      }
      return;
    }
    if (url.pathname === '/v1/sessions/sess_1/runs'
        || url.pathname === '/v1/runs') {
      const prefix = url.pathname === '/v1/runs' ? 'owned' : 'session';
      if (cursor === `run_${prefix}_next`) {
        json(response, 200, [{ runId: `run_${prefix}_3`, status: 'succeeded' }]);
      } else if (limit === '2') {
        response.writeHead(200, {
          'Content-Type': 'application/json',
          'X-AgentX-Run-Next-Cursor': `run_${prefix}_next`,
        });
        response.end(JSON.stringify([
          { runId: `run_${prefix}_1`, status: 'running' },
          { runId: `run_${prefix}_2`, status: 'running' },
        ]));
      } else {
        json(response, 200, [{ runId: `run_${prefix}_1`, status: 'running' }]);
      }
      return;
    }
    json(response, 404, { code: 'not_found', message: 'not found' });
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({
      baseUrl,
      token: 'embed-token',
    });
    const sessions = [];
    for await (const session of client.iterateSessions({
      title: 'Report', pageSize: 2,
    })) {
      sessions.push(session.sessionId);
    }
    assert.deepEqual(sessions, ['sess_1', 'sess_2', 'sess_3']);
    assert.deepEqual(seen.slice(-2).map((entry) => entry.search), [
      '?limit=2&title=Report',
      '?limit=2&cursor=session_next&title=Report',
    ]);
    const sessionRuns = [];
    for await (const run of client.iterateRuns('sess_1', {
      status: 'failed', pageSize: 2,
    })) {
      sessionRuns.push(run.runId);
    }
    assert.deepEqual(sessionRuns, [
      'run_session_1', 'run_session_2', 'run_session_3',
    ]);
    assert.deepEqual(seen.slice(-2).map((entry) => entry.search), [
      '?limit=2&status=failed',
      '?limit=2&cursor=run_session_next&status=failed',
    ]);
    const ownedRuns = [];
    for await (const run of client.iterateOwnedRuns({
      status: 'succeeded', pageSize: 2,
    })) {
      ownedRuns.push(run.runId);
    }
    assert.deepEqual(ownedRuns, ['run_owned_1', 'run_owned_2', 'run_owned_3']);
    assert.deepEqual(seen.slice(-2).map((entry) => entry.search), [
      '?limit=2&status=succeeded',
      '?limit=2&cursor=run_owned_next&status=succeeded',
    ]);
    assert.ok(seen.every((entry) => entry.authorization === 'Bearer embed-token'));
  });
});

test('getCurrentLimits reads the caller quota windows with bearer auth', async () => {
  let seen = null;
  await withServer((request, response) => {
    seen = {
      method: request.method,
      path: request.url,
      authorization: request.headers.authorization,
    };
    json(response, 200, {
      runStarts: {
        limit: 10, used: 1,
        windowStart: '2026-12-26T00:00:00Z',
        windowEnd: '2026-12-26T00:05:00Z',
      },
      tokens: {
        limit: 1000, used: 25,
        windowStart: '2026-12-26T00:00:00Z',
        windowEnd: '2026-12-26T01:00:00Z',
      },
      cost: {
        currency: 'USD', limit: 5.5, used: 0.25,
        windowStart: '2026-12-26T00:00:00Z',
        windowEnd: '2026-12-27T00:00:00Z',
      },
    });
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({ baseUrl, token: 'embed-token' });
    const limits = await client.getCurrentLimits();
    assert.equal(limits.runStarts.limit, 10);
    assert.equal(limits.runStarts.used, 1);
    assert.equal(limits.tokens.used, 25);
    assert.equal(limits.cost.currency, 'USD');
    assert.equal(limits.cost.limit, 5.5);
    assert.equal(seen.method, 'GET');
    assert.equal(seen.path, '/v1/limits/current');
    assert.equal(seen.authorization, 'Bearer embed-token');
  });
});

test('user OAuth connection helpers use public embed endpoints', async () => {
  const seen = [];
  await withServer(async (request, response) => {
    const url = new URL(request.url, 'http://localhost');
    const body = await readBody(request);
    seen.push({
      method: request.method,
      path: url.pathname,
      authorization: request.headers.authorization,
      body,
    });
    if (url.pathname === '/v1/oauth/user-connections') {
      json(response, 200, [{
        provider: 'crm', connected: true,
        expiresAt: '2026-12-26T01:00:00Z', updatedAt: '2026-12-26T00:00:00Z',
      }]);
    } else if (url.pathname === '/v1/oauth/user-connections/crm/authorize') {
      json(response, 200, {
        provider: 'crm',
        authorizationUrl: 'https://provider.example/authorize?state=state-1',
        state: 'state-1',
        expiresAt: '2026-12-26T00:10:00Z',
      });
    } else if (url.pathname === '/v1/oauth/user-connections/crm/complete') {
      json(response, 200, {
        provider: 'crm', connected: true,
        expiresAt: '2026-12-26T01:00:00Z', updatedAt: '2026-12-26T00:00:00Z',
      });
    } else if (url.pathname === '/v1/oauth/user-connections/crm/revoke') {
      json(response, 200, {
        provider: 'crm', connected: false,
        expiresAt: null, updatedAt: '2026-12-26T00:00:00Z',
      });
    } else {
      json(response, 404, { code: 'not_found', message: 'not found' });
    }
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({ baseUrl, token: 'embed-token' });
    const connections = await client.listUserConnections();
    assert.equal(connections[0].provider, 'crm');
    assert.equal(connections[0].connected, true);

    const started = await client.startUserAuthorization('crm');
    assert.equal(started.state, 'state-1');
    assert.ok(started.authorizationUrl.startsWith('https://provider.example/authorize'));

    const completed = await client.completeUserAuthorization('crm', {
      state: 'state-1', code: 'code-1',
    });
    assert.equal(completed.connected, true);
    const revoked = await client.revokeUserConnection('crm');
    assert.equal(revoked.connected, false);

    assert.equal(seen[0].method, 'GET');
    assert.equal(seen[0].path, '/v1/oauth/user-connections');
    assert.equal(seen[0].authorization, 'Bearer embed-token');
    assert.equal(seen[1].method, 'POST');
    assert.equal(seen[1].path, '/v1/oauth/user-connections/crm/authorize');
    assert.equal(seen[2].method, 'POST');
    assert.equal(seen[2].path, '/v1/oauth/user-connections/crm/complete');
    assert.deepEqual(JSON.parse(seen[2].body), { state: 'state-1', code: 'code-1' });
    assert.equal(seen[3].path, '/v1/oauth/user-connections/crm/revoke');
    assert.equal(seen[3].body, '');
  });
});

test('audit helpers forward filters and unwrap the audit cursor header', async () => {
  const seen = [];
  await withServer((request, response) => {
    const url = new URL(request.url, 'http://localhost');
    seen.push({
      method: request.method,
      path: url.pathname,
      search: url.search,
      authorization: request.headers.authorization,
    });
    if (url.pathname === '/v1/audit/tool-calls') {
      const firstEvent = {
        runId: 'run_1', externalUserId: 'alice', toolCallId: 'call_1',
        toolName: 'lookup_customer', eventType: 'tool.call.started',
        sequence: 3, occurredAt: '2026-12-26T00:00:00Z',
      };
      const twoPerPage = url.searchParams.get('limit') === '2';
      let items = [firstEvent];
      let headers = { 'X-AgentX-Audit-Next-Cursor': 'audit-next' };
      if (twoPerPage && url.searchParams.get('cursor') !== 'audit_next_2') {
        items = [
          firstEvent,
          { ...firstEvent, toolCallId: 'call_2', sequence: 4 },
        ];
        headers = { 'X-AgentX-Audit-Next-Cursor': 'audit_next_2' };
      } else if (twoPerPage) {
        items = [{ ...firstEvent, toolCallId: 'call_3', sequence: 5 }];
        headers = {};
      }
      response.writeHead(200, {
        'Content-Type': 'application/json',
        ...headers,
      });
      response.end(JSON.stringify(items));
    } else if (url.pathname === '/v1/audit/tool-calls/summary') {
      json(response, 200, {
        totalEvents: 3, startedEvents: 1, completedEvents: 1, failedEvents: 1,
        tools: [{
          toolName: 'lookup_customer', totalEvents: 3,
          startedEvents: 1, completedEvents: 1, failedEvents: 1,
        }],
      });
    } else if (url.pathname === '/v1/audit/tool-calls/export') {
      response.writeHead(200, {
        'Content-Type': 'text/csv; charset=utf-8',
        'X-AgentX-Audit-Next-Cursor': 'export-next',
      });
      response.end('runId,externalUserId,toolName\nexport_1,alice,lookup_customer\n');
    } else if (url.pathname === '/v1/audit/tool-calls/deliver') {
      response.writeHead(200, {
        'Content-Type': 'application/json',
        'X-AgentX-Audit-Next-Cursor': 'deliver-next',
      });
      response.end(JSON.stringify({ delivered: true, rows: 2 }));
    } else {
      json(response, 404, { code: 'not_found', message: 'not found' });
    }
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({ baseUrl, token: 'embed-token' });
    const filters = {
      limit: 10,
      runId: 'run_1',
      externalUserId: 'alice',
      toolName: 'lookup_customer',
      eventType: 'tool.call.started',
      from: '2026-12-26T00:00:00Z',
      to: '2026-12-27T00:00:00Z',
      cursor: 'audit cursor/1',
    };
    const page = await client.listAuditToolCalls(filters);
    assert.equal(page.items[0].toolCallId, 'call_1');
    assert.equal(page.nextCursor, 'audit-next');
    const expectedQuery = new URLSearchParams({
      limit: '10',
      runId: 'run_1',
      externalUserId: 'alice',
      toolName: 'lookup_customer',
      eventType: 'tool.call.started',
      from: '2026-12-26T00:00:00Z',
      to: '2026-12-27T00:00:00Z',
      cursor: 'audit cursor/1',
    });
    assert.equal(seen[0].path, '/v1/audit/tool-calls');
    assert.equal(seen[0].search, `?${expectedQuery}`);
    assert.equal(seen[0].authorization, 'Bearer embed-token');

    const summary = await client.summarizeAuditToolCalls({
      runId: 'run_1',
      from: '2026-12-26T00:00:00Z',
      to: '2026-12-27T00:00:00Z',
    });
    assert.equal(summary.totalEvents, 3);
    assert.equal(summary.tools[0].toolName, 'lookup_customer');
    assert.equal(seen[1].path, '/v1/audit/tool-calls/summary');
    const summaryQuery = new URLSearchParams(seen[1].search);
    assert.equal(summaryQuery.get('runId'), 'run_1');
    assert.equal(summaryQuery.get('from'), '2026-12-26T00:00:00Z');
    assert.equal(summaryQuery.get('to'), '2026-12-27T00:00:00Z');

    const exported = await client.exportAuditToolCalls({
      format: 'csv', maxRows: 2, runId: 'run_1', cursor: 'audit cursor/1',
    });
    assert.equal(exported.text,
      'runId,externalUserId,toolName\nexport_1,alice,lookup_customer\n');
    assert.equal(exported.nextCursor, 'export-next');
    assert.ok(exported.contentType.startsWith('text/csv'));
    assert.equal(seen[2].path, '/v1/audit/tool-calls/export');
    const exportQuery = new URLSearchParams(seen[2].search);
    assert.equal(exportQuery.get('format'), 'csv');
    assert.equal(exportQuery.get('maxRows'), '2');
    assert.equal(exportQuery.get('runId'), 'run_1');
    assert.equal(exportQuery.get('cursor'), 'audit cursor/1');

    const delivered = await client.deliverAuditToolCalls({
      runId: 'run_1',
      from: '2026-12-26T00:00:00Z',
      to: '2026-12-27T00:00:00Z',
      cursor: 'audit cursor/1',
    });
    assert.equal(delivered.delivered, true);
    assert.equal(delivered.rows, 2);
    assert.equal(delivered.nextCursor, 'deliver-next');
    assert.equal(seen[3].method, 'POST');
    assert.equal(seen[3].path, '/v1/audit/tool-calls/deliver');
    assert.equal(seen[3].authorization, 'Bearer embed-token');
    const deliverQuery = new URLSearchParams(seen[3].search);
    assert.equal(deliverQuery.get('runId'), 'run_1');
    assert.equal(deliverQuery.get('from'), '2026-12-26T00:00:00Z');
    assert.equal(deliverQuery.get('to'), '2026-12-27T00:00:00Z');
    assert.equal(deliverQuery.get('cursor'), 'audit cursor/1');
    const auditEvents = [];
    for await (const event of client.iterateAuditToolCalls({
      runId: 'run_1',
      eventType: 'tool.call.started',
      pageSize: 2,
    })) {
      auditEvents.push(event.toolCallId);
    }
    assert.deepEqual(auditEvents, ['call_1', 'call_2', 'call_3']);
    assert.deepEqual(seen.slice(-2).map((entry) => entry.search), [
      '?limit=2&runId=run_1&eventType=tool.call.started',
      '?limit=2&runId=run_1&eventType=tool.call.started&cursor=audit_next_2',
    ]);
    assert.equal(seen.at(-1).authorization, 'Bearer embed-token');
  });
});

test('streamRun parses chunk-split SSE data and listEvents resumes with after', async () => {
  let seenPath = '';
  let seenAuth = '';
  const listCalls = [];
  await withServer(async (request, response) => {
    if (request.url === '/v1/runs/run_1/events'
        || request.url.startsWith('/v1/runs/run_1/events?')) {
      listCalls.push({
        path: request.url,
        authorization: request.headers.authorization,
      });
      const search = new URL(request.url, 'http://localhost').searchParams;
      const limitOne = search.get('limit') === '1';
      const limitTwo = search.get('limit') === '2';
      let items = [{ sequence: 3, type: 'run.completed' }];
      let pageHeader = {};
      if (limitOne) pageHeader = { 'X-AgentX-Run-Event-Next-After': '3' };
      if (limitTwo) {
        if (search.get('after') === '2') {
          items = [{ sequence: 3, type: 'run.completed' }];
        } else {
          items = [
            { sequence: 1, type: 'run.started' },
            { sequence: 2, type: 'message.delta' },
          ];
          pageHeader = { 'X-AgentX-Run-Event-Next-After': '2' };
        }
      }
      response.writeHead(200, {
        'Content-Type': 'application/json',
        ...pageHeader,
      });
      response.end(JSON.stringify(items));
      return;
    }
    seenPath = request.url;
    seenAuth = request.headers.authorization;
    response.writeHead(200, {
      'Content-Type': 'text/event-stream',
      'Cache-Control': 'no-cache',
    });
    response.write(': keep-alive\n\n');
    response.write('event: heartbeat\ndata: not-json\n\n');
    response.write('id: 1\ndata: {"sequence":1,"type":"run.started"}\n\n');
    response.write('id: 2\ndata: {"sequence":2,');
    await new Promise((resolve) => setTimeout(resolve, 10));
    response.write('"type":"message.delta","text":"hel"}\n\n');
    response.write('id: 3\ndata: {"sequence":3,"type":"run.completed"}\n\n');
    response.end();
  }, async (baseUrl) => {
    let streamInit = null;
    const client = new AgentXEmbedClient({
      baseUrl,
      token: 'embed-token',
      fetch: async (url, init) => {
        if (String(url).includes('/events/stream')) streamInit = init;
        return globalThis.fetch(url, init);
      },
    });
    const events = [];
    for await (const event of client.streamRun('run_1', { after: 2 })) {
      events.push(event);
    }
    assert.equal(seenAuth, 'Bearer embed-token');
    assert.equal(seenPath, '/v1/runs/run_1/events/stream?after=2');
    assert.equal(streamInit.cache, 'no-store');
    assert.equal(streamInit.redirect, 'error');
    assert.deepEqual(events, [
      { sequence: 1, type: 'run.started' },
      { sequence: 2, type: 'message.delta', text: 'hel' },
      { sequence: 3, type: 'run.completed' },
    ]);
    assert.deepEqual(await client.listEvents('run_1'),
      [{ sequence: 3, type: 'run.completed' }]);
    assert.deepEqual(await client.listEvents('run_1', { after: 2 }),
      [{ sequence: 3, type: 'run.completed' }]);
    assert.deepEqual(await client.listEvents('run_1', {
      after: 2,
      type: 'run.completed',
      limit: 1,
    }), [{ sequence: 3, type: 'run.completed' }]);
    assert.deepEqual(await client.listEventsPage('run_1', {
      after: 2,
      type: 'run.completed',
      limit: 1,
    }), {
      items: [{ sequence: 3, type: 'run.completed' }],
      nextAfter: 3,
    });
    assert.deepEqual(await client.listEventsPage('run_1', { after: 3 }), {
      items: [{ sequence: 3, type: 'run.completed' }],
      nextAfter: null,
    });
    assert.deepEqual(listCalls, [
      { path: '/v1/runs/run_1/events', authorization: 'Bearer embed-token' },
      { path: '/v1/runs/run_1/events?after=2', authorization: 'Bearer embed-token' },
      {
        path: '/v1/runs/run_1/events?after=2&type=run.completed&limit=1',
        authorization: 'Bearer embed-token',
      },
      {
        path: '/v1/runs/run_1/events?after=2&type=run.completed&limit=1',
        authorization: 'Bearer embed-token',
      },
      { path: '/v1/runs/run_1/events?after=3', authorization: 'Bearer embed-token' },
    ]);
    const allEvents = [];
    for await (const event of client.iterateEvents('run_1', { pageSize: 2 })) {
      allEvents.push(event);
    }
    assert.deepEqual(allEvents, [
      { sequence: 1, type: 'run.started' },
      { sequence: 2, type: 'message.delta' },
      { sequence: 3, type: 'run.completed' },
    ]);
    assert.deepEqual(listCalls.slice(-2), [
      { path: '/v1/runs/run_1/events?limit=2', authorization: 'Bearer embed-token' },
      {
        path: '/v1/runs/run_1/events?after=2&limit=2',
        authorization: 'Bearer embed-token',
      },
    ]);
    for await (const event of client.streamRun('run_1', {
      after: 2,
      type: 'run.completed',
    })) {
      void event;
    }
    assert.equal(seenPath, '/v1/runs/run_1/events/stream?after=2&type=run.completed');
  });

  await withServer((request, response) => {
    json(response, 200, { runId: 'run_1', status: 'succeeded' });
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({ baseUrl, token: 'embed-token' });
    await assert.rejects(async () => {
      for await (const event of client.streamRun('run_1')) {
        void event;
      }
    }, (error) => error instanceof AgentXEmbedError
      && error.message === 'AgentX stream did not return text/event-stream');
  });

  const preAborted = new AbortController();
  preAborted.abort();
  let preAbortedRequests = 0;
  const preAbortedClient = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async () => {
      preAbortedRequests += 1;
      throw new Error('fetch must not run for an aborted iterator');
    },
  });
  await assert.rejects(async () => {
    for await (const event of preAbortedClient.iterateEvents('run_1', {
      signal: preAborted.signal,
    })) {
      void event;
    }
  }, (error) => error?.name === 'AbortError');
  assert.equal(preAbortedRequests, 0);

  const inFlight = new AbortController();
  let eventSignal = null;
  let eventFetchCalls = 0;
  const inFlightClient = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async (_url, init) => {
      eventFetchCalls += 1;
      eventSignal = init.signal;
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('fetch was not aborted')), 500);
        init.signal?.addEventListener('abort', () => {
          clearTimeout(timer);
          reject(init.signal.reason ?? new DOMException('Aborted', 'AbortError'));
        }, { once: true });
      });
    },
  });
  const pendingPage = inFlightClient.listEventsPage('run_1', {
    after: 0,
    signal: inFlight.signal,
  });
  await new Promise((resolve) => setTimeout(resolve, 10));
  assert.equal(eventSignal, inFlight.signal);
  inFlight.abort();
  await assert.rejects(pendingPage, (error) => error?.name === 'AbortError');
  assert.equal(eventFetchCalls, 1);

  const readController = new AbortController();
  let readSignal = null;
  const readClient = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async (_url, init) => {
      readSignal = init.signal;
      return new Response('[]', {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    },
  });
  assert.deepEqual(await readClient.listEvents('run_1', {
    signal: readController.signal,
  }), []);
  assert.equal(readSignal, readController.signal);

  const preAbortedApprovals = new AbortController();
  preAbortedApprovals.abort();
  let preAbortedApprovalCalls = 0;
  const preAbortedApprovalClient = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async () => {
      preAbortedApprovalCalls += 1;
      throw new Error('fetch must not run for an aborted iterator');
    },
  });
  await assert.rejects(async () => {
    for await (const approval of preAbortedApprovalClient.iterateApprovals('run_1', {
      signal: preAbortedApprovals.signal,
    })) {
      void approval;
    }
  }, (error) => error?.name === 'AbortError');
  assert.equal(preAbortedApprovalCalls, 0);

  const sessionAbort = new AbortController();
  let sessionSignal = null;
  let sessionFetches = 0;
  const sessionAbortClient = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async (_url, init) => {
      sessionFetches += 1;
      sessionSignal = init.signal;
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('fetch was not aborted')), 500);
        init.signal?.addEventListener('abort', () => {
          clearTimeout(timer);
          reject(init.signal.reason ?? new DOMException('Aborted', 'AbortError'));
        }, { once: true });
      });
    },
  });
  const pendingSessions = sessionAbortClient.listSessions({
    limit: 1,
    signal: sessionAbort.signal,
  });
  await new Promise((resolve) => setTimeout(resolve, 10));
  assert.equal(sessionSignal, sessionAbort.signal);
  sessionAbort.abort();
  await assert.rejects(pendingSessions, (error) => error?.name === 'AbortError');
  assert.equal(sessionFetches, 1);

  const readMethodsAbort = new AbortController();
  const readSignalCapture = [];
  const readMethodsClient = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async (_url, init) => {
      readSignalCapture.push(init.signal);
      return new Response('{}', {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    },
  });
  const readMethodsSignal = readMethodsAbort.signal;
  await readMethodsClient.getSession('ses_1', { signal: readMethodsSignal });
  await readMethodsClient.getApproval('run_1', 'apr_1', { signal: readMethodsSignal });
  await readMethodsClient.getCurrentLimits({ signal: readMethodsSignal });
  await readMethodsClient.listUserConnections({ signal: readMethodsSignal });
  await readMethodsClient.summarizeAuditToolCalls({
    from: '2026-01-01T00:00:00Z',
    to: '2026-01-02T00:00:00Z',
    signal: readMethodsSignal,
  });
  const exported = await readMethodsClient.exportAuditToolCalls({
    format: 'jsonl',
    signal: readMethodsSignal,
  });
  assert.equal(exported.text, '{}');
  assert.equal(readSignalCapture.length, 6);
  assert.ok(readSignalCapture.every((value) => value === readMethodsSignal));

  const writeMethodsAbort = new AbortController();
  const writeMethodsSignal = writeMethodsAbort.signal;
  const writeSignalCapture = [];
  const writeMethodsClient = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async (_url, init) => {
      writeSignalCapture.push(init.signal);
      return new Response('{}', {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    },
  });
  await writeMethodsClient.createSession({ title: 'signal', signal: writeMethodsSignal });
  await writeMethodsClient.renameSession('ses_1', 'renamed', { signal: writeMethodsSignal });
  await writeMethodsClient.startRun('ses_1', 'hello', {
    idempotencyKey: 'idem_signal',
    signal: writeMethodsSignal,
  });
  await writeMethodsClient.cancelRun('run_1', { signal: writeMethodsSignal });
  await writeMethodsClient.startUserAuthorization('provider_1', {
    signal: writeMethodsSignal,
  });
  await writeMethodsClient.completeUserAuthorization('provider_1', {
    state: 'state_1',
    code: 'code_1',
    signal: writeMethodsSignal,
  });
  await writeMethodsClient.revokeUserConnection('provider_1', {
    signal: writeMethodsSignal,
  });
  await writeMethodsClient.deliverAuditToolCalls({ signal: writeMethodsSignal });
  await writeMethodsClient.approve('run_1', 'apr_1', {
    reason: 'ok',
    signal: writeMethodsSignal,
  });
  await writeMethodsClient.reject('run_1', 'apr_1', { signal: writeMethodsSignal });
  await writeMethodsClient.decideBatch([
    { runId: 'run_1', approvalId: 'apr_1', decision: 'approve' },
  ], { signal: writeMethodsSignal });
  assert.equal(writeSignalCapture.length, 11);
  assert.ok(writeSignalCapture.every((value) => value === writeMethodsSignal));
});

test('waitForRun polls until a terminal status and honours the timeout', async () => {
  let calls = 0;
  await withServer((request, response) => {
    calls += 1;
    if (calls < 3) {
      json(response, 200, { runId: 'run_1', status: 'running' });
    } else {
      json(response, 200, {
        runId: 'run_1',
        status: 'succeeded',
        reply: 'done',
      });
    }
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({ baseUrl, token: 'embed-token' });
    const run = await client.waitForRun('run_1', { intervalMs: 1, timeoutMs: 1000 });
    assert.equal(run.status, 'succeeded');
    assert.equal(run.reply, 'done');
    assert.equal(calls, 3);
  });

  await withServer((request, response) => {
    json(response, 200, { runId: 'run_slow', status: 'running' });
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({ baseUrl, token: 'embed-token' });
    await assert.rejects(
      client.waitForRun('run_slow', { intervalMs: 1, timeoutMs: 15 }),
      (error) => error instanceof AgentXEmbedError && error.code === 'wait_timeout',
    );
  });

  const controller = new AbortController();
  let seenSignal = null;
  const client = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async (_url, init) => {
      seenSignal = init.signal;
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('fetch was not aborted')), 500);
        init.signal?.addEventListener('abort', () => {
          clearTimeout(timer);
          reject(init.signal.reason ?? new DOMException('Aborted', 'AbortError'));
        }, { once: true });
      });
    },
  });
  const pending = client.waitForRun('run_1', {
    intervalMs: 1,
    timeoutMs: 1000,
    signal: controller.signal,
  });
  await new Promise((resolve) => setTimeout(resolve, 10));
  assert.equal(seenSignal, controller.signal);
  controller.abort();
  await assert.rejects(pending, (error) => error?.name === 'AbortError');

  let hangingSignal = null;
  const hangingClient = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async (_url, init) => {
      hangingSignal = init.signal;
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('fetch was not aborted')), 500);
        init.signal?.addEventListener('abort', () => {
          clearTimeout(timer);
          reject(init.signal.reason ?? new DOMException('Aborted', 'AbortError'));
        }, { once: true });
      });
    },
  });
  await assert.rejects(
    hangingClient.waitForRun('run_1', { intervalMs: 1, timeoutMs: 20 }),
    (error) => error instanceof AgentXEmbedError && error.code === 'wait_timeout',
  );
  assert.equal(hangingSignal.aborted, true);

  const signalTimeoutController = new AbortController();
  let signalTimeoutSignal = null;
  const signalTimeoutClient = new AgentXEmbedClient({
    baseUrl: 'http://localhost',
    token: 'embed-token',
    fetch: async (_url, init) => {
      signalTimeoutSignal = init.signal;
      return new Promise((resolve, reject) => {
        init.signal?.addEventListener('abort', () => {
          reject(init.signal.reason ?? new DOMException('Aborted', 'AbortError'));
        }, { once: true });
      });
    },
  });
  await assert.rejects(
    signalTimeoutClient.waitForRun('run_1', {
      intervalMs: 1, timeoutMs: 20, signal: signalTimeoutController.signal,
    }),
    (error) => error instanceof AgentXEmbedError && error.code === 'wait_timeout',
  );
  assert.equal(signalTimeoutSignal, signalTimeoutController.signal);
  assert.equal(signalTimeoutController.signal.aborted, false);
  signalTimeoutController.abort();
});

test('approval helpers use the public approval endpoints and pending cursor header', async () => {
  const seen = [];
  await withServer(async (request, response) => {
    const url = new URL(request.url, 'http://localhost');
    const body = await readBody(request);
    seen.push({
      method: request.method,
      path: url.pathname,
      search: url.search,
      authorization: request.headers.authorization,
      body,
    });
    if (url.pathname === '/v1/runs/run_1/approvals') {
      const twoPerPage = url.searchParams.get('limit') === '2';
      const firstApproval = {
        approvalId: 'apr_1', status: 'pending', approvalsReceived: 0, requiredApprovals: 2,
      };
      let items = [firstApproval];
      let headers = url.searchParams.get('limit') === '1'
        ? { 'X-AgentX-Approval-Next-Cursor': 'cur_run' }
        : {};
      if (twoPerPage && url.searchParams.get('cursor') !== 'cur_run_2') {
        items = [firstApproval, { ...firstApproval, approvalId: 'apr_2' }];
        headers = { 'X-AgentX-Approval-Next-Cursor': 'cur_run_2' };
      } else if (twoPerPage) {
        items = [{ ...firstApproval, approvalId: 'apr_3' }];
        headers = {};
      }
      response.writeHead(200, {
        'Content-Type': 'application/json',
        ...headers,
      });
      response.end(JSON.stringify(items));
    } else if (url.pathname === '/v1/runs/run_1/approvals/apr_1/votes') {
      const twoPerPage = url.searchParams.get('limit') === '2';
      const firstVote = {
        approverExternalUserId: 'approver-1',
        decidedAt: '2026-12-26T00:00:00Z',
        reason: 'looks good',
      };
      let items = [firstVote];
      let headers = url.searchParams.get('limit') === '1'
        ? { 'X-AgentX-Approval-Vote-Next-Cursor': 'vote_next' }
        : {};
      if (twoPerPage && url.searchParams.get('cursor') !== 'vote_next_2') {
        items = [firstVote, { ...firstVote, approverExternalUserId: 'approver-2' }];
        headers = { 'X-AgentX-Approval-Vote-Next-Cursor': 'vote_next_2' };
      } else if (twoPerPage) {
        items = [{ ...firstVote, approverExternalUserId: 'approver-3' }];
        headers = {};
      }
      response.writeHead(200, {
        'Content-Type': 'application/json',
        ...headers,
      });
      response.end(JSON.stringify(items));
    } else if (url.pathname === '/v1/runs/run_1/approvals/apr_1') {
      json(response, 200, {
        approvalId: 'apr_1', status: 'pending', approvalsReceived: 0, requiredApprovals: 2,
      });
    } else if (url.pathname === '/v1/approvals/pending') {
      const twoPerPage = url.searchParams.get('limit') === '2';
      let items = [{ approvalId: 'apr_2' }];
      let headers = { 'X-AgentX-Approval-Next-Cursor': 'cur_2' };
      if (twoPerPage && url.searchParams.get('cursor') !== 'pending_next_2') {
        items = [{ approvalId: 'apr_2' }, { approvalId: 'apr_3' }];
        headers = { 'X-AgentX-Approval-Next-Cursor': 'pending_next_2' };
      } else if (twoPerPage) {
        items = [{ approvalId: 'apr_4' }];
        headers = {};
      }
      response.writeHead(200, {
        'Content-Type': 'application/json',
        ...headers,
      });
      response.end(JSON.stringify(items));
    } else if (url.pathname.endsWith('/approve')) {
      json(response, 200, { approvalId: 'apr_1', status: 'approved' });
    } else if (url.pathname.endsWith('/reject')) {
      json(response, 200, { approvalId: 'apr_1', status: 'rejected' });
    } else if (url.pathname === '/v1/approvals/batch-decide') {
      json(response, 200, { results: [{ index: 0, ok: true }] });
    } else {
      json(response, 404, { code: 'not_found', message: 'not found' });
    }
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({ baseUrl, token: 'embed-token' });
    const approvals = await client.listApprovals('run_1');
    assert.equal(approvals[0].approvalId, 'apr_1');
    const page = await client.listPendingApprovals({
      limit: 5,
      toolName: 'create_refund',
      externalUserId: 'alice',
      cursor: 'cur_1',
    });
    assert.deepEqual(page.items, [{ approvalId: 'apr_2' }]);
    assert.equal(page.nextCursor, 'cur_2');
    assert.equal((await client.approve(
      'run_1', 'apr_1', { reason: 'looks good' })).status, 'approved');
    assert.equal((await client.reject(
      'run_1', 'apr_1', { reason: 'missing info' })).status, 'rejected');
    const batch = await client.decideBatch([
      { runId: 'run_1', approvalId: 'apr_1', decision: 'approve', reason: 'batch ok' },
    ]);
    assert.equal(batch.results[0].ok, true);
    assert.equal(seen[0].authorization, 'Bearer embed-token');
    assert.equal(seen[1].search,
      '?limit=5&toolName=create_refund&externalUserId=alice&cursor=cur_1');
    assert.equal(seen[2].method, 'POST');
    assert.equal(seen[2].path, '/v1/runs/run_1/approvals/apr_1/approve');
    assert.deepEqual(JSON.parse(seen[2].body), { reason: 'looks good' });
    assert.equal(seen[3].path, '/v1/runs/run_1/approvals/apr_1/reject');
    assert.deepEqual(JSON.parse(seen[3].body), { reason: 'missing info' });
    assert.deepEqual(JSON.parse(seen[4].body), {
      decisions: [{
        runId: 'run_1', approvalId: 'apr_1', decision: 'approve', reason: 'batch ok',
      }],
    });
    assert.equal((await client.approve('run_1', 'apr_1')).status, 'approved');
    assert.equal(seen[5].body, '');
    const votes = await client.listApprovalVotes('run_1', 'apr_1');
    assert.equal(votes[0].approverExternalUserId, 'approver-1');
    assert.equal(votes[0].reason, 'looks good');
    assert.equal(seen[6].method, 'GET');
    assert.equal(seen[6].path, '/v1/runs/run_1/approvals/apr_1/votes');
    assert.equal(seen[6].authorization, 'Bearer embed-token');
    await client.listApprovalVotes('run_1', 'apr_1', { limit: 1 });
    assert.equal(seen.at(-1).search, '?limit=1');
    const votePage = await client.listApprovalVotesPage('run_1', 'apr_1', {
      limit: 1,
      cursor: 'vote_cur',
    });
    assert.deepEqual(votePage, {
      items: [{
        approverExternalUserId: 'approver-1',
        decidedAt: '2026-12-26T00:00:00Z',
        reason: 'looks good',
      }],
      nextCursor: 'vote_next',
    });
    assert.equal(seen.at(-1).search, '?limit=1&cursor=vote_cur');
    const filteredApprovals = await client.listApprovals('run_1', {
      status: 'pending',
      toolName: 'create_refund',
      limit: 1,
    });
    assert.equal(filteredApprovals[0].approvalId, 'apr_1');
    assert.equal(seen.at(-1).search, '?status=pending&toolName=create_refund&limit=1');
    const approvalPage = await client.listApprovalsPage('run_1', {
      status: 'pending',
      toolName: 'create_refund',
      limit: 1,
      cursor: 'cur_0',
    });
    assert.deepEqual(approvalPage, {
      items: [{
        approvalId: 'apr_1', status: 'pending', approvalsReceived: 0, requiredApprovals: 2,
      }],
      nextCursor: 'cur_run',
    });
    assert.equal(seen.at(-1).search,
      '?status=pending&toolName=create_refund&limit=1&cursor=cur_0');
    const detail = await client.getApproval('run_1', 'apr_1');
    assert.equal(detail.approvalId, 'apr_1');
    assert.equal(detail.status, 'pending');
    assert.equal(seen.at(-1).method, 'GET');
    assert.equal(seen.at(-1).path, '/v1/runs/run_1/approvals/apr_1');
    assert.equal(seen.at(-1).authorization, 'Bearer embed-token');
    const iteratedApprovals = [];
    for await (const approval of client.iterateApprovals('run_1', {
      status: 'pending',
      pageSize: 2,
    })) {
      iteratedApprovals.push(approval.approvalId);
    }
    assert.deepEqual(iteratedApprovals, ['apr_1', 'apr_2', 'apr_3']);
    assert.deepEqual(
      seen.slice(-2).map((entry) => ({ path: entry.path, search: entry.search })),
      [
        { path: '/v1/runs/run_1/approvals', search: '?status=pending&limit=2' },
        {
          path: '/v1/runs/run_1/approvals',
          search: '?status=pending&limit=2&cursor=cur_run_2',
        },
      ],
    );
    const iteratedVotes = [];
    for await (const vote of client.iterateApprovalVotes('run_1', 'apr_1', {
      pageSize: 2,
    })) {
      iteratedVotes.push(vote.approverExternalUserId);
    }
    assert.deepEqual(iteratedVotes, ['approver-1', 'approver-2', 'approver-3']);
    assert.deepEqual(
      seen.slice(-2).map((entry) => ({ path: entry.path, search: entry.search })),
      [
        {
          path: '/v1/runs/run_1/approvals/apr_1/votes',
          search: '?limit=2',
        },
        {
          path: '/v1/runs/run_1/approvals/apr_1/votes',
          search: '?limit=2&cursor=vote_next_2',
        },
      ],
    );
    const pendingApprovals = [];
    for await (const approval of client.iteratePendingApprovals({
      toolName: 'create_refund',
      externalUserId: 'alice',
      pageSize: 2,
    })) {
      pendingApprovals.push(approval.approvalId);
    }
    assert.deepEqual(pendingApprovals, ['apr_2', 'apr_3', 'apr_4']);
    assert.deepEqual(seen.slice(-2).map((entry) => entry.search), [
      '?limit=2&toolName=create_refund&externalUserId=alice',
      '?limit=2&toolName=create_refund&externalUserId=alice&cursor=pending_next_2',
    ]);
  });
});

test('pagination iterators reject cursors that do not advance', async () => {
  const seen = [];
  let cycleSessions = false;
  let emptySessions = false;
  let malformedEventCursor = null;
  const headers = new Map([
    ['/v1/runs/run_1/events', ['X-AgentX-Run-Event-Next-After', '3']],
    ['/v1/runs/run_1/approvals', ['X-AgentX-Approval-Next-Cursor', 'same']],
    ['/v1/runs/run_1/approvals/apr_1/votes',
      ['X-AgentX-Approval-Vote-Next-Cursor', 'same']],
    ['/v1/sessions', ['X-AgentX-Session-Next-Cursor', 'same']],
    ['/v1/sessions/sess_1/runs', ['X-AgentX-Run-Next-Cursor', 'same']],
    ['/v1/runs', ['X-AgentX-Run-Next-Cursor', 'same']],
    ['/v1/approvals/pending', ['X-AgentX-Approval-Next-Cursor', 'same']],
    ['/v1/audit/tool-calls', ['X-AgentX-Audit-Next-Cursor', 'same']],
  ]);
  await withServer((request, response) => {
    const [path, search] = request.url.split('?');
    seen.push(search ? `${path}?${search}` : path);
    const header = headers.get(path);
    if (!header) {
      json(response, 404, { code: 'not_found', message: 'not found' });
      return;
    }
    if (path === '/v1/runs/run_1/events' && malformedEventCursor !== null) {
      response.writeHead(200, {
        'Content-Type': 'application/json',
        'X-AgentX-Run-Event-Next-After': malformedEventCursor,
      });
      response.end(JSON.stringify([{}]));
      return;
    }
    if (path === '/v1/sessions' && cycleSessions) {
      const cursor = new URL(request.url, 'http://localhost').searchParams.get('cursor');
      response.writeHead(200, {
        'Content-Type': 'application/json',
        'X-AgentX-Session-Next-Cursor': cursor === 'cycle-a' ? 'cycle-b' : 'cycle-a',
      });
      response.end(JSON.stringify([{}]));
      return;
    }
    if (path === '/v1/sessions' && emptySessions) {
      response.writeHead(200, {
        'Content-Type': 'application/json',
        'X-AgentX-Session-Next-Cursor': '',
      });
      response.end(JSON.stringify([{}]));
      return;
    }
    response.writeHead(200, {
      'Content-Type': 'application/json',
      [header[0]]: header[1],
    });
    response.end(JSON.stringify([{}]));
  }, async (baseUrl) => {
    const client = new AgentXEmbedClient({ baseUrl, token: 'embed-token' });
    const failingIterations = [
      [() => client.iterateEvents('run_1', { after: 3, pageSize: 1 }),
        'Event pagination cursor did not advance'],
      [() => client.iterateApprovals('run_1', { cursor: 'same', pageSize: 1 }),
        'Approval pagination cursor did not advance'],
      [() => client.iterateApprovalVotes('run_1', 'apr_1', {
        cursor: 'same', pageSize: 1,
      }), 'Approval vote pagination cursor did not advance'],
      [() => client.iterateSessions({ cursor: 'same', pageSize: 1 }),
        'Session pagination cursor did not advance'],
      [() => client.iterateRuns('sess_1', { cursor: 'same', pageSize: 1 }),
        'Run pagination cursor did not advance'],
      [() => client.iterateOwnedRuns({ cursor: 'same', pageSize: 1 }),
        'Run pagination cursor did not advance'],
      [() => client.iteratePendingApprovals({ cursor: 'same', pageSize: 1 }),
        'Approval pagination cursor did not advance'],
      [() => client.iterateAuditToolCalls({ cursor: 'same', pageSize: 1 }),
        'Audit pagination cursor did not advance'],
    ];
    for (const [start, message] of failingIterations) {
      await assert.rejects(async () => {
        for await (const item of start()) {
          void item;
        }
      }, new RegExp(message));
    }
    assert.equal(seen.length, failingIterations.length);
    cycleSessions = true;
    const beforeCycle = seen.length;
    await assert.rejects(async () => {
      for await (const item of client.iterateSessions({
        cursor: 'cycle-a', pageSize: 1,
      })) {
        void item;
      }
    }, /Session pagination cursor did not advance/);
    assert.equal(seen.length - beforeCycle, 2);
    cycleSessions = false;
    for (const badCursor of [
      'not-a-number', '', ' ', '1e2', '-1', '1.5', '9007199254740992',
    ]) {
      malformedEventCursor = badCursor;
      const beforeMalformed = seen.length;
      await assert.rejects(
        client.listEventsPage('run_1', { after: 0, limit: 1 }),
        /Event pagination cursor did not advance/,
      );
      assert.equal(seen.length - beforeMalformed, 1);
      const beforeMalformedIteration = seen.length;
      await assert.rejects(async () => {
        for await (const item of client.iterateEvents('run_1', {
          after: 0, pageSize: 1,
        })) {
          void item;
        }
      }, /Event pagination cursor did not advance/);
      assert.equal(seen.length - beforeMalformedIteration, 1);
    }
    emptySessions = true;
    const beforeEmpty = seen.length;
    await assert.rejects(async () => {
      for await (const item of client.iterateSessions({ pageSize: 1 })) {
        void item;
      }
    }, /Session pagination cursor did not advance/);
    assert.equal(seen.length - beforeEmpty, 1);
    const beforeEmptyPage = seen.length;
    await assert.rejects(
      client.listSessions({ limit: 1 }),
      /Session pagination cursor did not advance/,
    );
    assert.equal(seen.length - beforeEmptyPage, 1);
  });
});
