#!/usr/bin/env node
// Load-generator helper for scripts/verify-load-benchmark.ps1.
// Reads a JSON payload from stdin and writes one JSON result to stdout.
// It never persists or prints credentials, tokens, prompts or model/tool text:
// SSE frames and HTTP response bodies are reduced to status codes and event
// metadata (sequence/type) in memory before they leave this process.

import { execFile } from 'node:child_process';

// The public RunView serializes status in lowercase (for example "succeeded").
const TERMINAL_STATUSES = new Set(['succeeded', 'failed', 'cancelled']);
const TERMINAL_EVENTS = new Set(['run.completed', 'run.failed', 'run.cancelled']);
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function readPayload() {
  const chunks = [];
  for await (const chunk of process.stdin) chunks.push(chunk);
  return JSON.parse(Buffer.concat(chunks).toString('utf8'));
}

async function httpJson(url, options = {}, timeoutMs = 30000) {
  const response = await fetch(url, { ...options, signal: AbortSignal.timeout(timeoutMs) });
  const text = await response.text();
  let body = null;
  if (text) {
    try { body = JSON.parse(text); } catch { body = null; }
  }
  return { status: response.status, body };
}

async function mapPool(items, concurrency, fn) {
  const results = new Array(items.length);
  let next = 0;
  const width = Math.max(1, Math.min(concurrency || 1, items.length));
  async function worker() {
    while (true) {
      const index = next++;
      if (index >= items.length) return;
      results[index] = await fn(items[index], index);
    }
  }
  await Promise.all(Array.from({ length: width }, () => worker()));
  return results;
}

function authHeaders(token) {
  return { Authorization: `Bearer ${token}` };
}

function jsonHeaders(token) {
  return { ...authHeaders(token), 'Content-Type': 'application/json' };
}

async function createSession(base, token, title) {
  const response = await httpJson(`${base}/v1/sessions`, {
    method: 'POST',
    headers: jsonHeaders(token),
    body: JSON.stringify({ title })
  }, 30000);
  if (response.status !== 200 && response.status !== 201) {
    throw new Error(`session_create_http_${response.status}`);
  }
  if (!response.body || typeof response.body.sessionId !== 'string') {
    throw new Error('session_create_missing_id');
  }
  return response.body.sessionId;
}

async function startRun(base, token, sessionId, message, idempotencyKey) {
  const headers = jsonHeaders(token);
  if (idempotencyKey) headers['Idempotency-Key'] = idempotencyKey;
  const response = await httpJson(
    `${base}/v1/sessions/${encodeURIComponent(sessionId)}/runs`,
    { method: 'POST', headers, body: JSON.stringify({ message }) },
    30000
  );
  return {
    status: response.status,
    runId: response.body && typeof response.body.runId === 'string' ? response.body.runId : null
  };
}

async function waitRun(base, token, runId, deadline) {
  while (Date.now() < deadline) {
    let response;
    try {
      response = await httpJson(`${base}/v1/runs/${encodeURIComponent(runId)}`, {
        headers: authHeaders(token)
      }, 15000);
    } catch {
      await sleep(50);
      continue;
    }
    if (response.status === 200 && response.body && typeof response.body.status === 'string') {
      if (TERMINAL_STATUSES.has(response.body.status)) return response.body.status;
    } else if (response.status === 401 || response.status === 403 || response.status === 404) {
      return `HTTP_${response.status}`;
    }
    await sleep(25);
  }
  return 'TIMEOUT';
}

async function commandRuns(payload) {
  const bases = payload.bases;
  const token = payload.token;
  const count = payload.count;
  const startedAt = performance.now();
  const sessionId = await createSession(bases[0], token, 'verify-load-benchmark runs');
  const indexes = Array.from({ length: count }, (_, i) => i);
  const enqueue = await mapPool(indexes, payload.concurrency || 16, async (i) => {
    const base = bases[i % bases.length];
    const t0 = performance.now();
    try {
      const result = await startRun(
        base, token, sessionId, `${payload.messagePrefix}${i}`, `${payload.runTag}-${i}`
      );
      return {
        index: i,
        ok: result.status === 202 || result.status === 200,
        status: result.status,
        runId: result.runId,
        latencyMs: performance.now() - t0
      };
    } catch {
      return { index: i, ok: false, status: 0, runId: null, latencyMs: performance.now() - t0 };
    }
  });
  const deadline = Date.now() + (payload.waitTimeoutMs || 120000);
  const withRun = enqueue.filter((item) => item.runId);
  const terminal = await mapPool(withRun, payload.pollConcurrency || 24, async (item) => ({
    runId: item.runId,
    status: await waitRun(
      bases[item.index % bases.length], token, item.runId, deadline
    )
  }));
  return {
    sessionId,
    enqueue,
    terminal,
    elapsedMs: performance.now() - startedAt
  };
}

async function commandEnqueue(payload) {
  const bases = payload.bases;
  const token = payload.token;
  const sessionId = await createSession(bases[0], token, payload.sessionTitle || 'verify-load-benchmark');
  const indexes = Array.from({ length: payload.count }, (_, i) => i);
  const results = await mapPool(indexes, payload.concurrency || 16, async (i) => {
    const base = bases[i % bases.length];
    const t0 = performance.now();
    try {
      const result = await startRun(
        base, token, sessionId, `${payload.messagePrefix}${i}`, `${payload.runTag}-${i}`
      );
      return {
        index: i,
        ok: result.status === 202 || result.status === 200,
        status: result.status,
        runId: result.runId,
        latencyMs: performance.now() - t0
      };
    } catch {
      return { index: i, ok: false, status: 0, runId: null, latencyMs: performance.now() - t0 };
    }
  });
  return { sessionId, results };
}

function parseSseFrame(frame) {
  let id = null;
  let data = '';
  for (const line of frame.split('\n')) {
    if (line.startsWith('id:')) {
      id = line.slice(3).trim();
    } else if (line.startsWith('data:')) {
      data += line.slice(5).trimStart();
    }
  }
  if (!id || !data) return null;
  let type = null;
  try {
    const event = JSON.parse(data);
    type = typeof event.type === 'string' ? event.type : null;
    if (event.sequence !== undefined && event.sequence !== null) id = String(event.sequence);
  } catch {
    return null;
  }
  if (!type) return null;
  return { sequence: Number(id), type };
}

async function commandSse(payload) {
  const bases = payload.bases;
  const token = payload.token;
  const count = payload.count;
  const sessionId = await createSession(bases[0], token, 'verify-load-benchmark sse');
  const indexes = Array.from({ length: count }, (_, i) => i);
  const results = await mapPool(indexes, count, async (i) => {
    let runId = null;
    try {
      const startBase = bases[i % bases.length];
      const streamBase = bases[(i + 1) % bases.length];
      const started = await startRun(
        startBase, token, sessionId, `slow:${payload.messagePrefix}${i}`,
        `${payload.runTag}-${i}`
      );
      if (!started.runId || (started.status !== 202 && started.status !== 200)) {
        return { index: i, error: `enqueue_http_${started.status}` };
      }
      runId = started.runId;
      const controller = new AbortController();
      const timeout = setTimeout(() => controller.abort(), payload.streamTimeoutMs || 30000);
      let response;
      try {
        response = await fetch(
          `${streamBase}/v1/runs/${encodeURIComponent(runId)}/events/stream`,
          { headers: authHeaders(token), signal: controller.signal }
        );
      } catch {
        clearTimeout(timeout);
        return { index: i, runId, error: 'stream_connect_failed' };
      }
      if (response.status !== 200 || !response.body) {
        clearTimeout(timeout);
        return { index: i, runId, error: `stream_http_${response.status}` };
      }
      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = '';
      let first = null;
      let terminal = null;
      let eventCount = 0;
      let parseErrors = 0;
      try {
        while (!terminal) {
          const { value, done } = await reader.read();
          if (done) break;
          buffer = (buffer + decoder.decode(value, { stream: true })).replace(/\r\n/g, '\n');
          let separator;
          while (!terminal && (separator = buffer.indexOf('\n\n')) >= 0) {
            const frame = buffer.slice(0, separator);
            buffer = buffer.slice(separator + 2);
            const parsed = parseSseFrame(frame);
            if (!parsed || !Number.isFinite(parsed.sequence)) {
              if (frame.trim() && !frame.startsWith(':')) parseErrors++;
              continue;
            }
            eventCount++;
            const receivedAtMs = Date.now();
            if (!first) first = { ...parsed, receivedAtMs };
            if (TERMINAL_EVENTS.has(parsed.type)) terminal = { ...parsed, receivedAtMs };
          }
        }
      } catch (error) {
        if (!terminal) {
          try { await reader.cancel(); } catch { /* ignore */ }
          return {
            index: i, runId, error: error && error.name === 'AbortError'
              ? 'stream_timeout' : 'stream_read_failed', first, eventCount
          };
        }
      } finally {
        clearTimeout(timeout);
        if (terminal) {
          try { await reader.cancel(); } catch { /* ignore */ }
        }
      }
      return {
        index: i,
        runId,
        first,
        terminal,
        eventCount,
        parseErrors,
        streamBaseIndex: (i + 1) % bases.length
      };
    } catch (error) {
      return {
        index: i,
        runId,
        error: error && typeof error.message === 'string' && error.message.startsWith('session')
          ? error.message : 'sse_task_failed'
      };
    }
  });
  return { sessionId, results };
}

async function commandApprovals(payload) {
  const bases = payload.bases;
  const token = payload.token;
  const tasks = [];
  for (let approvalIndex = 0; approvalIndex < payload.approvals.length; approvalIndex++) {
    const approval = payload.approvals[approvalIndex];
    const decisions = approval.mode === 'approve'
      ? ['approve', 'approve', 'approve', 'approve']
      : ['approve', 'approve', 'reject', 'reject'];
    for (const decision of decisions) {
      tasks.push({
        approvalIndex,
        runId: approval.runId,
        approvalId: approval.approvalId,
        decision
      });
    }
  }
  const startedAt = performance.now();
  const responses = await mapPool(tasks, tasks.length, async (task, index) => {
    const base = bases[index % bases.length];
    try {
      const response = await httpJson(
        `${base}/v1/runs/${encodeURIComponent(task.runId)}/approvals/${encodeURIComponent(task.approvalId)}/${task.decision}`,
        {
          method: 'POST',
          headers: { ...authHeaders(token), 'Content-Type': 'application/json' },
          body: '{}'
        },
        20000
      );
      return { approvalIndex: task.approvalIndex, decision: task.decision, status: response.status };
    } catch {
      return { approvalIndex: task.approvalIndex, decision: task.decision, status: 0 };
    }
  });
  return { responses, elapsedMs: performance.now() - startedAt };
}

async function commandUpload(payload) {
  const base = payload.baseUrl;
  const kbId = payload.kbId;
  const cookie = payload.cookie;
  const csrf = payload.csrf;
  const results = await mapPool(payload.documents, payload.concurrency || 2, async (doc, index) => {
    try {
      const form = new FormData();
      form.append('file', new Blob([doc.content], { type: 'text/plain' }), doc.filename);
      const response = await fetch(
        `${base}/console/api/knowledge-bases/${encodeURIComponent(kbId)}/documents`,
        {
          method: 'POST',
          headers: {
            Cookie: cookie,
            'X-AgentX-CSRF-Token': csrf,
            Origin: base
          },
          body: form,
          signal: AbortSignal.timeout(60000)
        }
      );
      let body = null;
      try { body = await response.json(); } catch { body = null; }
      return {
        index,
        status: response.status,
        documentId: body && typeof body.documentId === 'string' ? body.documentId : null
      };
    } catch {
      return { index, status: 0, documentId: null };
    }
  });
  return { results };
}

function sampleHeapOnce(command, pid) {
  return new Promise((resolve) => {
    execFile(command, [String(pid), 'GC.heap_info'], { timeout: 5000, windowsHide: true },
      (error, stdout) => {
        if (error) return resolve(null);
        const match = /garbage-first heap[^\n]*?used\s+(\d+)K/i.exec(stdout)
          || /heap\s+total\s+\d+K,\s+used\s+(\d+)K/i.exec(stdout)
          || /used\s+(\d+)K/i.exec(stdout);
        return resolve(match ? Number(match[1]) : null);
      });
  });
}

async function commandKnowledge(payload) {
  const bases = payload.bases;
  const kbId = payload.kbId;
  const cookie = payload.cookie;
  const csrf = payload.csrf;
  const queries = payload.queries;
  const heapPeaks = new Map();
  const inFlight = new Set();
  const sample = (pid) => {
    if (inFlight.has(pid)) return;
    inFlight.add(pid);
    sampleHeapOnce(payload.jcmd, pid).then((kb) => {
      inFlight.delete(pid);
      if (kb !== null && Number.isFinite(kb)) {
        heapPeaks.set(pid, Math.max(heapPeaks.get(pid) || 0, kb));
      }
    }).catch(() => { inFlight.delete(pid); });
  };
  const sampler = payload.jcmd && Array.isArray(payload.pids) && payload.pids.length
    ? setInterval(() => { for (const pid of payload.pids) sample(pid); }, payload.heapIntervalMs || 200)
    : null;
  if (sampler) for (const pid of payload.pids) sample(pid);
  const indexes = Array.from({ length: payload.count }, (_, i) => i);
  const startedAt = performance.now();
  const calls = await mapPool(indexes, payload.concurrency || 4, async (i) => {
    const base = bases[i % bases.length];
    const spec = typeof queries[i % queries.length] === 'string'
      ? { query: queries[i % queries.length] }
      : queries[i % queries.length];
    const body = { query: spec.query };
    if (Array.isArray(spec.roles)) body.roles = spec.roles;
    const t0 = performance.now();
    try {
      const response = await httpJson(
        `${base}/console/api/knowledge-bases/${encodeURIComponent(kbId)}/search-test`,
        {
          method: 'POST',
          headers: {
            Cookie: cookie,
            'X-AgentX-CSRF-Token': csrf,
            Origin: base,
            'Content-Type': 'application/json'
          },
          body: JSON.stringify(body)
        },
        payload.requestTimeoutMs || 60000
      );
      const hitList = response.body && Array.isArray(response.body.hits)
        ? response.body.hits : [];
      const hits = response.body && Array.isArray(response.body.hits)
        ? response.body.hits.length : null;
      const chunkIds = hitList
        .map((hit) => (hit && typeof hit.chunkId === 'string' ? hit.chunkId : null))
        .filter((value) => value !== null);
      const documentIds = hitList
        .map((hit) => (hit && typeof hit.documentId === 'string' ? hit.documentId : null))
        .filter((value) => value !== null);
      return {
        index: i,
        status: response.status,
        latencyMs: performance.now() - t0,
        hits,
        chunkIds,
        documentIds,
        contextChars: response.body && typeof response.body.contextChars === 'number'
          ? response.body.contextChars : null
      };
    } catch {
      return {
        index: i, status: 0, latencyMs: performance.now() - t0,
        hits: null, chunkIds: [], documentIds: [], contextChars: null
      };
    }
  });
  if (sampler) clearInterval(sampler);
  if (payload.jcmd && Array.isArray(payload.pids) && payload.pids.length) {
    await sleep(300);
    for (const pid of payload.pids) {
      const kb = await sampleHeapOnce(payload.jcmd, pid);
      if (kb !== null && Number.isFinite(kb)) {
        heapPeaks.set(pid, Math.max(heapPeaks.get(pid) || 0, kb));
      }
    }
  }
  return {
    calls,
    elapsedMs: performance.now() - startedAt,
    heapPeaks: [...heapPeaks.entries()].map(([pid, peakUsedKb]) => ({
      pid: Number(pid),
      peakUsedKb
    }))
  };
}

async function main() {
  const command = process.argv[2];
  const payload = await readPayload();
  const handlers = {
    runs: commandRuns,
    enqueue: commandEnqueue,
    sse: commandSse,
    approvals: commandApprovals,
    upload: commandUpload,
    knowledge: commandKnowledge
  };
  const handler = handlers[command];
  if (!handler) throw new Error('unknown_command');
  const result = await handler(payload);
  process.stdout.write(JSON.stringify(result));
}

main().catch((error) => {
  process.stderr.write(`verify-load-benchmark-helper failed: ${error && error.message
    ? error.message : 'unknown'}${String.fromCharCode(10)}`);
  process.exit(1);
});
