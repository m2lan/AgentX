/**
 * Headless second-host acceptance for the browser SDK: a plain Node process
 * issues a short-lived embed token through the admin API, then uses only
 * AgentXEmbedClient for session/run, SSE and terminal polling.
 *
 * Inputs (environment):
 *   AGENTX_BASE_URL                  e.g. http://127.0.0.1:18080
 *   AGENTX_ACCEPTANCE_ADMIN_KEY      host secret; never printed
 *   AGENTX_ACCEPTANCE_MESSAGE        optional, default "hello embed sdk"
 *   AGENTX_EXPECTED_REPLY            optional, default "AgentX echo: <message>"
 */

import { AgentXEmbedClient } from '../agentx-embed.mjs';

const baseUrl = process.env.AGENTX_BASE_URL;
const adminKey = process.env.AGENTX_ACCEPTANCE_ADMIN_KEY;
const message = process.env.AGENTX_ACCEPTANCE_MESSAGE || 'hello embed sdk';
const expectedReply = process.env.AGENTX_EXPECTED_REPLY || `AgentX echo: ${message}`;

if (!baseUrl || !adminKey) {
  throw new Error('AGENTX_BASE_URL and AGENTX_ACCEPTANCE_ADMIN_KEY are required');
}

const tokenResponse = await fetch(`${baseUrl.replace(/\/+$/, '')}/v1/embed-tokens`, {
  method: 'POST',
  headers: {
    'Content-Type': 'application/json',
    'X-AgentX-Admin-Key': adminKey,
  },
  body: JSON.stringify({
    tenantId: 'tenant-embed-sdk-node',
    workspaceId: 'workspace-1',
    externalUserId: 'node-host',
    agentId: 'agent-1',
    ttlSeconds: 120,
  }),
  signal: AbortSignal.timeout(10_000),
});
if (!tokenResponse.ok) {
  throw new Error(`embed token issuance failed (HTTP ${tokenResponse.status})`);
}
const issued = await tokenResponse.json();
if (!issued?.token) throw new Error('embed token response did not contain a token');

const client = new AgentXEmbedClient({ baseUrl, token: issued.token });
const session = await client.createSession({ title: 'embed sdk node acceptance' });
const started = await client.startRun(session.sessionId, message, {
  idempotencyKey: `embed-sdk-node-${Date.now()}`,
});

const signal = AbortSignal.timeout(30_000);
const counts = {};
let terminalEvent = null;
let lastSequence = 0;
for await (const event of client.streamRun(started.runId, { signal })) {
  counts[event.type] = (counts[event.type] || 0) + 1;
  if (typeof event.sequence === 'number') lastSequence = event.sequence;
  if (event.type === 'run.completed' || event.type === 'run.failed'
      || event.type === 'run.cancelled') {
    terminalEvent = event;
    break;
  }
}
if (!terminalEvent) throw new Error('SSE stream ended without a terminal event');
if (terminalEvent.type !== 'run.completed') {
  throw new Error(`run ended with ${terminalEvent.type}`);
}
if (!counts['run.started'] || !counts['message.delta']) {
  throw new Error(`missing expected events: ${JSON.stringify(counts)}`);
}

const finalRun = await client.waitForRun(started.runId, {
  intervalMs: 50,
  timeoutMs: 10_000,
  signal,
});
if (finalRun.status !== 'succeeded') throw new Error(`final status was ${finalRun.status}`);
if (finalRun.reply !== expectedReply) {
  throw new Error('final reply did not match the expected echo reply');
}

const events = await client.listEvents(started.runId);
if (!Array.isArray(events) || !events.some((event) => event.type === 'run.completed')) {
  throw new Error('listEvents did not return the completed event');
}
if (!events.some((event) => event.sequence === lastSequence)) {
  throw new Error('SSE last sequence was not present in listEvents');
}
const limitedEvents = await client.listEvents(started.runId, { limit: 1 });
if (!Array.isArray(limitedEvents) || limitedEvents.length !== 1) {
  throw new Error('listEvents limit did not return one event');
}
const limitedApprovals = await client.listApprovals(started.runId, { limit: 1 });
if (!Array.isArray(limitedApprovals) || limitedApprovals.length !== 0) {
  throw new Error('listApprovals limit did not preserve the empty Echo approval list');
}

console.log(`session=${session.sessionId}`);
console.log(`run=${started.runId}`);
console.log(`terminal=${terminalEvent.type}`);
console.log(`events=${JSON.stringify(counts)}`);
console.log(`lastSequence=${lastSequence}`);
console.log('listLimits=true');
console.log(`reply=${finalRun.reply}`);
console.log('EMBED SDK NODE HOST ACCEPTANCE PASSED');
