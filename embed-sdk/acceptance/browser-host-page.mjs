import './csp-guard.mjs';
import { AgentXEmbedClient } from './agentx-embed.mjs';
import { attachAgentXFrame } from './agentx-frame-host.mjs';
import './agentx-chat.mjs';

const out = document.getElementById('acceptance-result');
function report(status, text) {
  out.dataset.status = status;
  out.textContent = text;
}

async function waitForFrameHeight(frame, timeoutMs = 15_000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    const height = Number.parseInt(frame.style.height, 10);
    if (Number.isInteger(height) && height > 0) return height;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  throw new Error('iframe did not apply a positive resize height');
}

try {
  const params = new URLSearchParams(location.hash.slice(1));
  const scenario = new URLSearchParams(location.search).get('scenario') || 'baseline';
  const baseUrl = params.get('baseUrl');
  const token = params.get('token');
  const message = params.get('message');
  const expectedReply = params.get('expectedReply');
  // Do not leave the token in the address/history once the module has it.
  history.replaceState(null, '', location.pathname);
  if (!baseUrl || !token || !message || !expectedReply) {
    throw new Error('missing browser acceptance config');
  }
  if (!window.__agentxCspGuardReady || !Array.isArray(window.__agentxCspViolations)) {
    throw new Error('CSP violation recorder was not installed');
  }
  let cspHeaderStrict = false;
  if (scenario === 'strict-csp') {
    const response = await fetch(location.pathname, { cache: 'no-store' });
    const header = response.headers.get('content-security-policy') || '';
    if (!header) throw new Error('strict CSP response header was missing');
    if (/unsafe-inline|unsafe-eval/i.test(header)) {
      throw new Error('strict CSP response header allowed unsafe directives');
    }
    for (const directive of ["default-src 'self'", "script-src 'self'", "style-src 'self'"]) {
      if (!header.includes(directive)) {
        throw new Error(`strict CSP response header was missing ${directive}`);
      }
    }
    cspHeaderStrict = true;
  }

  const client = new AgentXEmbedClient({ baseUrl, token });
  const session = await client.createSession({ title: 'browser sdk acceptance' });
  const started = await client.startRun(session.sessionId, message, {
    idempotencyKey: `browser-sdk-${Date.now()}`,
  });
  const signal = AbortSignal.timeout(30_000);
  const counts = {};
  let terminal = null;
  let lastSequence = 0;
  for await (const event of client.streamRun(started.runId, { signal })) {
    counts[event.type] = (counts[event.type] || 0) + 1;
    if (typeof event.sequence === 'number') lastSequence = event.sequence;
    if (event.type === 'run.completed' || event.type === 'run.failed'
        || event.type === 'run.cancelled') {
      terminal = event;
      break;
    }
  }
  if (!terminal) throw new Error('SSE stream ended without a terminal event');
  if (terminal.type !== 'run.completed') throw new Error(`run ended with ${terminal.type}`);
  if (!counts['run.started'] || !counts['message.delta']) {
    throw new Error('missing expected SDK events');
  }
  const finalRun = await client.waitForRun(started.runId, {
    intervalMs: 50, timeoutMs: 10_000, signal,
  });
  if (finalRun.status !== 'succeeded') throw new Error(`final status was ${finalRun.status}`);
  if (finalRun.reply !== expectedReply) throw new Error('SDK reply did not match expected');
  const events = await client.listEvents(started.runId);
  if (!Array.isArray(events) || !events.some((event) => event.type === 'run.completed')) {
    throw new Error('listEvents did not return the completed event');
  }
  if (!events.some((event) => event.sequence === lastSequence)) {
    throw new Error('SSE last sequence was not present in listEvents');
  }
  const eventTail = await client.listEvents(started.runId, {
    after: lastSequence - 1,
  });
  if (!Array.isArray(eventTail)
      || eventTail.length !== 1
      || eventTail[0].sequence !== lastSequence
      || eventTail[0].type !== 'run.completed') {
    throw new Error('listEvents after did not return only the final event');
  }
  const noEventsAfter = await client.listEvents(started.runId, {
    after: lastSequence,
  });
  if (!Array.isArray(noEventsAfter) || noEventsAfter.length !== 0) {
    throw new Error('listEvents after lastSequence was not empty');
  }
  const deltaEvents = await client.listEvents(started.runId, { type: 'message.delta' });
  if (!Array.isArray(deltaEvents)
      || deltaEvents.length !== counts['message.delta']
      || deltaEvents.some((event) => event.type !== 'message.delta')) {
    throw new Error('listEvents type did not return only message.delta events');
  }
  const completedEvents = await client.listEvents(started.runId, {
    after: lastSequence - 1,
    type: 'run.completed',
  });
  if (!Array.isArray(completedEvents)
      || completedEvents.length !== 1
      || completedEvents[0].type !== 'run.completed') {
    throw new Error('listEvents after and type did not return only the final event');
  }
  const unknownTypeEvents = await client.listEvents(started.runId, {
    type: 'no.such-browser-event',
  });
  if (!Array.isArray(unknownTypeEvents) || unknownTypeEvents.length !== 0) {
    throw new Error('listEvents unknown type was not empty');
  }
  let invalidEventTypeStatus = 0;
  let invalidEventTypeCode = '';
  try {
    await client.listEvents(started.runId, { type: '   ' });
  } catch (error) {
    invalidEventTypeStatus = error?.status || 0;
    invalidEventTypeCode = error?.code || '';
  }
  if (invalidEventTypeStatus !== 400 || invalidEventTypeCode !== 'invalid_request') {
    throw new Error('listEvents did not reject a blank type filter');
  }
  const limitedDeltaEvents = await client.listEvents(started.runId, {
    type: 'message.delta',
    limit: 1,
  });
  if (!Array.isArray(limitedDeltaEvents)
      || limitedDeltaEvents.length !== 1
      || limitedDeltaEvents[0].type !== 'message.delta') {
    throw new Error('listEvents limit did not return exactly one delta');
  }
  const remainingDeltaEvents = await client.listEvents(started.runId, {
    type: 'message.delta',
    after: limitedDeltaEvents[0].sequence,
  });
  if (!Array.isArray(remainingDeltaEvents)
      || remainingDeltaEvents.length !== counts['message.delta'] - 1
      || remainingDeltaEvents.some((event) =>
        event.type !== 'message.delta'
        || event.sequence <= limitedDeltaEvents[0].sequence)) {
    throw new Error('listEvents limit page did not continue after the first sequence');
  }
  const deltaPage = await client.listEventsPage(started.runId, {
    type: 'message.delta',
    limit: 1,
  });
  if (!Array.isArray(deltaPage.items)
      || deltaPage.items.length !== 1
      || deltaPage.items[0].type !== 'message.delta'
      || deltaPage.nextAfter !== deltaPage.items[0].sequence) {
    throw new Error('listEventsPage did not expose the next after sequence');
  }
  const remainingDeltaPage = await client.listEventsPage(started.runId, {
    type: 'message.delta',
    after: deltaPage.nextAfter,
  });
  if (!Array.isArray(remainingDeltaPage.items)
      || remainingDeltaPage.items.length !== counts['message.delta'] - 1
      || remainingDeltaPage.items.some((event) =>
        event.type !== 'message.delta' || event.sequence <= deltaPage.nextAfter)
      || remainingDeltaPage.nextAfter !== null) {
    throw new Error('listEventsPage did not continue without a next after on the final page');
  }
  const iteratedEvents = [];
  for await (const event of client.iterateEvents(started.runId, { pageSize: 2 })) {
    iteratedEvents.push(event);
  }
  if (iteratedEvents.length !== events.length
      || iteratedEvents.some((event, index) =>
        event.sequence !== events[index].sequence
        || event.type !== events[index].type)) {
    throw new Error('iterateEvents did not match listEvents across pages');
  }
  let invalidEventLimitStatus = 0;
  let invalidEventLimitCode = '';
  try {
    await client.listEvents(started.runId, { limit: 0 });
  } catch (error) {
    invalidEventLimitStatus = error?.status || 0;
    invalidEventLimitCode = error?.code || '';
  }
  if (invalidEventLimitStatus !== 400 || invalidEventLimitCode !== 'invalid_request') {
    throw new Error('listEvents did not reject a zero limit');
  }
  const typedStreamEvents = [];
  for await (const event of client.streamRun(started.runId, {
    after: 0,
    type: 'message.delta',
  })) {
    typedStreamEvents.push(event);
  }
  if (typedStreamEvents.length !== counts['message.delta']
      || typedStreamEvents.some((event) => event.type !== 'message.delta')) {
    throw new Error('streamRun type did not return only message.delta events');
  }
  let invalidStreamTypeStatus = 0;
  let invalidStreamTypeCode = '';
  try {
    for await (const event of client.streamRun(started.runId, {
      after: 0,
      type: '   ',
    })) {
      void event;
    }
  } catch (error) {
    invalidStreamTypeStatus = error?.status || 0;
    invalidStreamTypeCode = error?.code || '';
  }
  if (invalidStreamTypeStatus !== 400 || invalidStreamTypeCode !== 'invalid_request') {
    throw new Error(
      `streamRun did not reject a blank type filter (status=${invalidStreamTypeStatus}, code=${invalidStreamTypeCode})`,
    );
  }
  const unknownStreamEvents = [];
  for await (const event of client.streamRun(started.runId, {
    after: 0,
    type: 'no.such-browser-event',
  })) {
    unknownStreamEvents.push(event);
  }
  if (unknownStreamEvents.length !== 0) {
    throw new Error('streamRun unknown type unexpectedly emitted events');
  }
  const badClient = new AgentXEmbedClient({
    baseUrl,
    token: 'not-a-valid-browser-token',
  });
  let unauthorizedStreamStatus = 0;
  let unauthorizedStreamCode = '';
  try {
    for await (const event of badClient.streamRun(started.runId, {
      after: 0,
      type: 'run.completed',
    })) {
      void event;
    }
  } catch (error) {
    unauthorizedStreamStatus = error?.status || 0;
    unauthorizedStreamCode = error?.code || '';
  }
  if (unauthorizedStreamStatus !== 401 || unauthorizedStreamCode !== 'unauthenticated') {
    throw new Error('streamRun did not reject an invalid token with 401 unauthenticated');
  }
  const approvals = await client.listApprovals(started.runId);
  const pendingApprovals = await client.listApprovals(started.runId, {
    status: 'pending',
  });
  const toolApprovals = await client.listApprovals(started.runId, {
    status: 'pending',
    toolName: 'create_refund',
  });
  if (!Array.isArray(approvals) || approvals.length !== 0
      || !Array.isArray(pendingApprovals) || pendingApprovals.length !== 0
      || !Array.isArray(toolApprovals) || toolApprovals.length !== 0) {
    throw new Error('listApprovals did not return an empty array for the echo run');
  }
  const emptyApprovalPage = await client.listApprovalsPage(started.runId, {
    limit: 1,
  });
  if (!Array.isArray(emptyApprovalPage.items)
      || emptyApprovalPage.items.length !== 0
      || emptyApprovalPage.nextCursor !== null) {
    throw new Error('listApprovalsPage did not return an empty page without a cursor');
  }
  let invalidApprovalCursorStatus = 0;
  let invalidApprovalCursorCode = '';
  try {
    await client.listApprovalsPage(started.runId, {
      limit: 1,
      cursor: 'not-a-cursor',
    });
  } catch (error) {
    invalidApprovalCursorStatus = error?.status || 0;
    invalidApprovalCursorCode = error?.code || '';
  }
  if (invalidApprovalCursorStatus !== 400
      || invalidApprovalCursorCode !== 'invalid_request') {
    throw new Error('listApprovalsPage did not reject an invalid cursor');
  }
  let missingApprovalStatus = 0;
  let missingApprovalCode = '';
  try {
    await client.getApproval(started.runId, 'apr_missing_browser');
  } catch (error) {
    missingApprovalStatus = error?.status || 0;
    missingApprovalCode = error?.code || '';
  }
  if (missingApprovalStatus !== 404 || missingApprovalCode !== 'not_found') {
    throw new Error('getApproval did not return the safe not-found error');
  }
  let invalidApprovalStatus = 0;
  let invalidApprovalCode = '';
  try {
    await client.listApprovals(started.runId, { status: 'bogus' });
  } catch (error) {
    invalidApprovalStatus = error?.status || 0;
    invalidApprovalCode = error?.code || '';
  }
  if (invalidApprovalStatus !== 400 || invalidApprovalCode !== 'invalid_request') {
    throw new Error('listApprovals did not reject an invalid status filter');
  }
  let invalidToolNameStatus = 0;
  let invalidToolNameCode = '';
  try {
    await client.listApprovals(started.runId, { toolName: '   ' });
  } catch (error) {
    invalidToolNameStatus = error?.status || 0;
    invalidToolNameCode = error?.code || '';
  }
  if (invalidToolNameStatus !== 400 || invalidToolNameCode !== 'invalid_request') {
    throw new Error('listApprovals did not reject a blank toolName filter');
  }
  const limitedApprovals = await client.listApprovals(started.runId, { limit: 1 });
  if (!Array.isArray(limitedApprovals) || limitedApprovals.length !== 0) {
    throw new Error('listApprovals limit did not preserve the empty echo approval list');
  }
  let invalidApprovalLimitStatus = 0;
  let invalidApprovalLimitCode = '';
  try {
    await client.listApprovals(started.runId, { limit: 0 });
  } catch (error) {
    invalidApprovalLimitStatus = error?.status || 0;
    invalidApprovalLimitCode = error?.code || '';
  }
  if (invalidApprovalLimitStatus !== 400 || invalidApprovalLimitCode !== 'invalid_request') {
    throw new Error('listApprovals did not reject a zero limit');
  }
  const sessions = await client.listSessions({ limit: 50 });
  if (!Array.isArray(sessions.items)
      || !sessions.items.some((item) => item.sessionId === session.sessionId)) {
    throw new Error('listSessions did not include the created session');
  }
  const titledSessions = await client.listSessions({
    limit: 50,
    title: 'SDK ACCEPTANCE',
  });
  if (!Array.isArray(titledSessions.items)
      || !titledSessions.items.some((item) => item.sessionId === session.sessionId)
      || titledSessions.items.some(
        (item) => !item.title.toLowerCase().includes('sdk acceptance'))) {
    throw new Error('listSessions title filter did not return the matching session');
  }
  const missingTitledSessions = await client.listSessions({
    limit: 50,
    title: 'no-such-browser-session-title',
  });
  if (!Array.isArray(missingTitledSessions.items)
      || missingTitledSessions.items.length !== 0) {
    throw new Error('listSessions title filter returned unexpected sessions');
  }
  let invalidTitleStatus = 0;
  let invalidTitleCode = '';
  try {
    await client.listSessions({ limit: 50, title: '   ' });
  } catch (error) {
    invalidTitleStatus = error?.status || 0;
    invalidTitleCode = error?.code || '';
  }
  if (invalidTitleStatus !== 400 || invalidTitleCode !== 'invalid_request') {
    throw new Error('listSessions did not reject a blank title filter');
  }
  const updatedSince = await client.listSessions({
    limit: 50,
    title: 'SDK ACCEPTANCE',
    updatedAfter: new Date(Date.now() - 300_000).toISOString(),
  });
  if (!Array.isArray(updatedSince.items)
      || !updatedSince.items.some((item) => item.sessionId === session.sessionId)) {
    throw new Error('listSessions updatedAfter did not include the recent session');
  }
  const updatedBefore = await client.listSessions({
    limit: 50,
    updatedAfter: new Date(Date.now() + 3_600_000).toISOString(),
  });
  if (!Array.isArray(updatedBefore.items) || updatedBefore.items.length !== 0) {
    throw new Error('listSessions updatedAfter did not exclude older sessions');
  }
  const updatedWindow = await client.listSessions({
    limit: 50,
    updatedAfter: new Date(Date.now() - 300_000).toISOString(),
    updatedBefore: new Date(Date.now() + 3_600_000).toISOString(),
  });
  if (!Array.isArray(updatedWindow.items)
      || !updatedWindow.items.some((item) => item.sessionId === session.sessionId)) {
    throw new Error('listSessions updatedBefore did not include the recent session');
  }
  const pastSessions = await client.listSessions({
    limit: 50,
    updatedBefore: new Date(Date.now() - 300_000).toISOString(),
  });
  if (!Array.isArray(pastSessions.items)
      || pastSessions.items.some((item) => item.sessionId === session.sessionId)) {
    throw new Error('listSessions updatedBefore did not exclude the recent session');
  }
  let invalidUpdatedAfterStatus = 0;
  let invalidUpdatedAfterCode = '';
  try {
    await client.listSessions({ limit: 50, updatedAfter: 'not-a-time' });
  } catch (error) {
    invalidUpdatedAfterStatus = error?.status || 0;
    invalidUpdatedAfterCode = error?.code || '';
  }
  if (invalidUpdatedAfterStatus !== 400 || invalidUpdatedAfterCode !== 'invalid_request') {
    throw new Error('listSessions did not reject an invalid updatedAfter filter');
  }
  let invalidUpdatedBeforeStatus = 0;
  let invalidUpdatedBeforeCode = '';
  try {
    await client.listSessions({ limit: 50, updatedBefore: 'not-a-time' });
  } catch (error) {
    invalidUpdatedBeforeStatus = error?.status || 0;
    invalidUpdatedBeforeCode = error?.code || '';
  }
  if (invalidUpdatedBeforeStatus !== 400 || invalidUpdatedBeforeCode !== 'invalid_request') {
    throw new Error('listSessions did not reject an invalid updatedBefore filter');
  }
  const sdkRenamed = await client.renameSession(
    session.sessionId, '  browser sdk renamed  ');
  if (sdkRenamed.title !== 'browser sdk renamed') {
    throw new Error('SDK rename did not return the trimmed title');
  }
  const renamedSession = await client.getSession(session.sessionId);
  if (renamedSession.title !== 'browser sdk renamed') {
    throw new Error('SDK rename did not persist the title');
  }
  const runs = await client.listRuns(session.sessionId, { limit: 50 });
  if (!Array.isArray(runs.items)
      || !runs.items.some((item) => item.runId === started.runId)) {
    throw new Error('listRuns did not include the created run');
  }
  const succeededRuns = await client.listRuns(session.sessionId, {
    limit: 50,
    status: 'succeeded',
  });
  if (!Array.isArray(succeededRuns.items)
      || !succeededRuns.items.some((item) => item.runId === started.runId)
      || succeededRuns.items.some((item) => item.status !== 'succeeded')) {
    throw new Error('listRuns status filter did not return only succeeded runs');
  }
  const failedRuns = await client.listRuns(session.sessionId, {
    limit: 50,
    status: 'failed',
  });
  if (!Array.isArray(failedRuns.items) || failedRuns.items.length !== 0) {
    throw new Error('listRuns failed filter returned unexpected runs');
  }
  const recentRuns = await client.listRuns(session.sessionId, {
    limit: 50,
    status: 'succeeded',
    createdAfter: new Date(Date.now() - 300_000).toISOString(),
  });
  if (!Array.isArray(recentRuns.items)
      || !recentRuns.items.some((item) => item.runId === started.runId)) {
    throw new Error('listRuns createdAfter did not include the recent run');
  }
  const futureRuns = await client.listRuns(session.sessionId, {
    limit: 50,
    createdAfter: new Date(Date.now() + 3_600_000).toISOString(),
  });
  if (!Array.isArray(futureRuns.items) || futureRuns.items.length !== 0) {
    throw new Error('listRuns createdAfter did not exclude older runs');
  }
  const recentRunsWithBefore = await client.listRuns(session.sessionId, {
    limit: 50,
    status: 'succeeded',
    createdAfter: new Date(Date.now() - 300_000).toISOString(),
    createdBefore: new Date(Date.now() + 3_600_000).toISOString(),
  });
  if (!Array.isArray(recentRunsWithBefore.items)
      || !recentRunsWithBefore.items.some((item) => item.runId === started.runId)) {
    throw new Error('listRuns createdBefore did not include the recent run');
  }
  const pastRuns = await client.listRuns(session.sessionId, {
    limit: 50,
    createdBefore: new Date(Date.now() - 300_000).toISOString(),
  });
  if (!Array.isArray(pastRuns.items)
      || pastRuns.items.some((item) => item.runId === started.runId)) {
    throw new Error('listRuns createdBefore did not exclude the recent run');
  }
  const ownedRuns = await client.listOwnedRuns({
    limit: 50,
    status: 'succeeded',
    createdAfter: new Date(Date.now() - 300_000).toISOString(),
    createdBefore: new Date(Date.now() + 3_600_000).toISOString(),
  });
  if (!Array.isArray(ownedRuns.items)
      || !ownedRuns.items.some((item) => item.runId === started.runId)) {
    throw new Error('listOwnedRuns did not include the recent run');
  }
  let invalidOwnedBeforeStatus = 0;
  let invalidOwnedBeforeCode = '';
  try {
    await client.listOwnedRuns({ limit: 50, createdBefore: 'not-a-time' });
  } catch (error) {
    invalidOwnedBeforeStatus = error?.status || 0;
    invalidOwnedBeforeCode = error?.code || '';
  }
  if (invalidOwnedBeforeStatus !== 400 || invalidOwnedBeforeCode !== 'invalid_request') {
    throw new Error('listOwnedRuns did not reject an invalid createdBefore filter');
  }
  let invalidCreatedAfterStatus = 0;
  let invalidCreatedAfterCode = '';
  try {
    await client.listRuns(session.sessionId, { limit: 50, createdAfter: 'not-a-time' });
  } catch (error) {
    invalidCreatedAfterStatus = error?.status || 0;
    invalidCreatedAfterCode = error?.code || '';
  }
  if (invalidCreatedAfterStatus !== 400 || invalidCreatedAfterCode !== 'invalid_request') {
    throw new Error('listRuns did not reject an invalid createdAfter filter');
  }
  let invalidCreatedBeforeStatus = 0;
  let invalidCreatedBeforeCode = '';
  try {
    await client.listRuns(session.sessionId, { limit: 50, createdBefore: 'not-a-time' });
  } catch (error) {
    invalidCreatedBeforeStatus = error?.status || 0;
    invalidCreatedBeforeCode = error?.code || '';
  }
  if (invalidCreatedBeforeStatus !== 400 || invalidCreatedBeforeCode !== 'invalid_request') {
    throw new Error('listRuns did not reject an invalid createdBefore filter');
  }

  const chat = document.createElement('agentx-chat');
  chat.setAttribute('base-url', baseUrl);
  chat.setAttribute('token', token);
  chat.setAttribute('theme', 'dark');
  chat.setAttribute('title', 'Browser acceptance');
  document.body.append(chat);
  await customElements.whenDefined('agentx-chat');
  const chatRoot = chat.shadowRoot;
  const chatRegion = chatRoot.querySelector('.chat');
  const chatHeadingId = chatRegion?.getAttribute('aria-labelledby');
  const chatHeading = chatHeadingId ? chatRoot.getElementById(chatHeadingId) : null;
  const chatLog = chatRoot.querySelector('.messages');
  const chatActions = chatRoot.querySelector('.actions');
  if (chatRegion?.getAttribute('role') !== 'region'
      || chatHeading?.textContent !== 'Browser acceptance'
      || chatRegion.getAttribute('aria-busy') !== 'false') {
    throw new Error('chat region/heading/busy semantics were not exposed');
  }
  if (chatLog?.getAttribute('role') !== 'log'
      || chatLog.getAttribute('aria-live') !== 'polite'
      || chatLog.getAttribute('aria-relevant') !== 'additions text'
      || chatRoot.querySelector('.status')?.getAttribute('role') !== 'status'
      || chatRoot.querySelector('textarea')?.getAttribute('aria-label') !== 'Message'
      || chatActions?.getAttribute('role') !== 'group'
      || !chatActions.getAttribute('aria-label')) {
    throw new Error('chat log/status/action semantics were not exposed');
  }
  const themeBg = getComputedStyle(chat).getPropertyValue('--agentx-chat-bg').trim();
  if (themeBg.toLowerCase() !== '#111827') {
    throw new Error('dark theme variable was not applied');
  }
  if (chatRoot.querySelector('style')) {
    throw new Error('chat Shadow DOM contained an inline style element');
  }
  if (!Array.isArray(chatRoot.adoptedStyleSheets) || chatRoot.adoptedStyleSheets.length === 0) {
    throw new Error('chat Shadow DOM styles were not attached as a constructable stylesheet');
  }
  const chatTextarea = chatRoot.querySelector('textarea');
  chatTextarea.value = 'IME composing Enter';
  const composingEnter = new KeyboardEvent('keydown', {
    key: 'Enter',
    code: 'Enter',
    bubbles: true,
    cancelable: true,
    isComposing: true,
  });
  chatTextarea.dispatchEvent(composingEnter);
  await new Promise((resolve) => setTimeout(resolve, 0));
  if (composingEnter.defaultPrevented) {
    throw new Error('composing Enter was unexpectedly prevented');
  }
  if (chatTextarea.value !== 'IME composing Enter'
      || chatRoot.querySelectorAll('.bubble.user').length !== 0
      || chatRegion.getAttribute('aria-busy') !== 'false') {
    throw new Error('composing Enter submitted the chat message');
  }
  chatTextarea.value = '';
  const chatCompleted = new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('chat component timed out')), 30_000);
    chat.addEventListener('agentx-run-complete', (event) => {
      clearTimeout(timer);
      resolve(event.detail);
    }, { once: true });
    chat.addEventListener('agentx-error', (event) => {
      clearTimeout(timer);
      reject(new Error(event.detail?.message || 'chat failed'));
    }, { once: true });
  });
  const chatIdempotencyKey = 'browser-chat-idempotency-v0189';
  const sent = chat.sendMessage(message, { idempotencyKey: chatIdempotencyKey });
  if (chatRegion.getAttribute('aria-busy') !== 'true') {
    throw new Error('chat aria-busy was not true while sending');
  }
  if (chat.isSending !== true) {
    throw new Error('chat isSending was not true while sending');
  }
  const chatRun = await chatCompleted;
  const sentChatRun = await sent;
  if (chat.isSending !== false) {
    throw new Error('chat isSending was not restored after completion');
  }
  if (!sentChatRun
      || sentChatRun.runId !== chatRun.runId
      || sentChatRun.reply !== expectedReply) {
    throw new Error('chat sendMessage did not resolve the final RunView');
  }
  if (chatRegion.getAttribute('aria-busy') !== 'false') {
    throw new Error('chat aria-busy was not restored after completion');
  }
  if (chatRun.status !== 'succeeded') throw new Error('chat run did not succeed');
  if (chatRun.reply !== expectedReply) throw new Error('chat reply did not match expected');
  const replayedChatRun = await client.startRun(chatRun.sessionId, message, {
    idempotencyKey: chatIdempotencyKey,
  });
  if (!replayedChatRun || replayedChatRun.runId !== chatRun.runId) {
    throw new Error('chat idempotency key did not replay the same run');
  }
  if (chat.sessionId !== chatRun.sessionId || chat.runId !== chatRun.runId) {
    throw new Error('chat identity getters did not match the completed run');
  }
  if (!chatRoot.querySelector('.bubble.user') || !chatRoot.querySelector('.bubble.assistant')) {
    throw new Error('chat component did not render both bubbles');
  }
  if (!chatRoot.textContent.includes(expectedReply)) {
    throw new Error('chat component did not render the expected reply');
  }
  const chatRenamed = await chat.renameSession('  browser chat renamed  ');
  if (chatRenamed.title !== 'browser chat renamed'
      || chatRenamed.sessionId !== chatRun.sessionId) {
    throw new Error('chat renameSession did not return the owned session view');
  }
  const renamedChatSession = await client.getSession(chatRun.sessionId);
  if (renamedChatSession.title !== 'browser chat renamed') {
    throw new Error('chat renameSession did not persist the title');
  }

  window.__agentxA11yReady = true;
  const axPassed = await new Promise((resolve) => {
    window.__agentxA11yContinue = resolve;
  });
  if (!axPassed) {
    throw new Error('browser accessibility tree did not expose chat semantics');
  }

  // Remove the token-bearing attribute before the DOM is dumped.
  chat.remove();

  const frame = document.createElement('iframe');
  frame.title = 'AgentX iframe acceptance';
  frame.style.width = '480px';
  frame.style.height = '420px';
  const frameLoaded = new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('iframe did not load in time')), 15_000);
    frame.addEventListener('load', () => { clearTimeout(timer); resolve(); }, { once: true });
  });
  const detachFrame = attachAgentXFrame(frame, {
    baseUrl,
    token,
    title: 'Iframe acceptance',
    sessionId: session.sessionId,
    theme: 'dark',
    frameUrl: '/agentx-frame.html',
  });
  if (frame.getAttribute('sandbox') !== 'allow-scripts allow-same-origin allow-forms') {
    throw new Error('iframe was not configured with the expected sandbox');
  }
  const configured = new URL(frame.getAttribute('src'), window.location.href);
  const configuredParams = new URLSearchParams(configured.hash.slice(1));
  if (configured.pathname !== '/agentx-frame.html'
      || configuredParams.get('title') !== 'Iframe acceptance'
      || configuredParams.get('session-id') !== session.sessionId
      || configuredParams.get('theme') !== 'dark') {
    throw new Error('iframe host helper did not set the expected fragment config');
  }
  document.body.append(frame);
  await frameLoaded;
  const appliedHeight = await waitForFrameHeight(frame);
  const heightBeforeForeignMessage = frame.style.height;
  window.dispatchEvent(new MessageEvent('message', {
    source: frame.contentWindow,
    origin: 'https://foreign.example',
    data: { type: 'agentx-frame:resize', height: appliedHeight + 999 },
  }));
  if (frame.style.height !== heightBeforeForeignMessage) {
    throw new Error('iframe host helper applied a message from a foreign origin');
  }
  const frameWindow = frame.contentWindow;
  const frameDoc = frame.contentDocument;
  if (!frameWindow || !frameDoc) throw new Error('iframe document was not accessible');
  if (frameWindow.location.hash !== '') {
    throw new Error('iframe page did not clear the fragment');
  }
  const frameChat = frameDoc.querySelector('agentx-chat');
  if (!frameChat) throw new Error('iframe did not render agentx-chat');
  if (frameChat.getAttribute('title') !== 'Iframe acceptance') {
    throw new Error('iframe did not apply the fragment title');
  }
  if (frameChat.getAttribute('session-id') !== session.sessionId) {
    throw new Error('iframe did not apply the fragment session-id');
  }
  if (frameChat.getAttribute('theme') !== 'dark'
      || getComputedStyle(frameChat).getPropertyValue('--agentx-chat-bg').trim() !== '#111827') {
    throw new Error('iframe did not apply the dark fragment theme');
  }
  const frameCompleted = new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('iframe chat timed out')), 30_000);
    frameChat.addEventListener('agentx-run-complete', (event) => {
      clearTimeout(timer);
      resolve(event.detail);
    }, { once: true });
    frameChat.addEventListener('agentx-error', (event) => {
      clearTimeout(timer);
      reject(new Error(event.detail?.message || 'iframe chat failed'));
    }, { once: true });
  });
  const frameSent = frameChat.sendMessage(message);
  const frameRun = await frameCompleted;
  await frameSent;
  if (frameRun.status !== 'succeeded') throw new Error('iframe chat run did not succeed');
  if (frameRun.reply !== expectedReply) {
    throw new Error('iframe chat reply did not match expected');
  }
  if (frameRun.sessionId !== session.sessionId) {
    throw new Error('iframe chat did not reuse the fragment session');
  }
  if (!frameChat.shadowRoot.textContent.includes(expectedReply)) {
    throw new Error('iframe chat did not render the expected reply');
  }
  if (frameChat.shadowRoot.querySelector('style')
      || !Array.isArray(frameChat.shadowRoot.adoptedStyleSheets)
      || frameChat.shadowRoot.adoptedStyleSheets.length === 0) {
    throw new Error('iframe chat did not use a constructable stylesheet');
  }
  const frameViolations = frameWindow.__agentxCspViolations;
  if (!Array.isArray(frameViolations)) {
    throw new Error('iframe CSP violation recorder was not installed');
  }
  if (frameViolations.length !== 0) {
    const directives = [...new Set(frameViolations.map((item) => item.directive))];
    throw new Error(`iframe produced CSP violations: ${directives.join(', ')}`);
  }
  detachFrame();
  frame.remove();

  const iteratedSessions = [];
  for await (const item of client.iterateSessions({ pageSize: 1 })) {
    iteratedSessions.push(item.sessionId);
  }
  const listedSessions = await client.listSessions({ limit: 50 });
  if (iteratedSessions.length < 2
      || iteratedSessions.length !== listedSessions.items.length
      || iteratedSessions.some(
        (sessionId, index) => sessionId !== listedSessions.items[index].sessionId,
      )) {
    throw new Error('iterateSessions did not match the full session list');
  }
  const iteratedSessionRuns = [];
  for await (const item of client.iterateRuns(session.sessionId, { pageSize: 1 })) {
    iteratedSessionRuns.push(item.runId);
  }
  const listedSessionRuns = await client.listRuns(session.sessionId, { limit: 50 });
  if (iteratedSessionRuns.length < 2
      || iteratedSessionRuns.length !== listedSessionRuns.items.length
      || iteratedSessionRuns.some(
        (runId, index) => runId !== listedSessionRuns.items[index].runId,
      )) {
    throw new Error('iterateRuns did not match the full session run list');
  }
  const iteratedOwnedRuns = [];
  for await (const item of client.iterateOwnedRuns({ pageSize: 1 })) {
    iteratedOwnedRuns.push(item.runId);
  }
  const listedOwnedRuns = await client.listOwnedRuns({ limit: 50 });
  if (iteratedOwnedRuns.length < 2
      || iteratedOwnedRuns.length !== listedOwnedRuns.items.length
      || iteratedOwnedRuns.some(
        (runId, index) => runId !== listedOwnedRuns.items[index].runId,
      )) {
    throw new Error('iterateOwnedRuns did not match the full owned run list');
  }
  const topViolations = window.__agentxCspViolations;
  if (!Array.isArray(topViolations) || topViolations.length !== 0) {
    const directives = [...new Set((topViolations || []).map((item) => item.directive))];
    throw new Error(`page produced CSP violations: ${directives.join(', ') || 'unknown'}`);
  }

  report('passed', [
    'BROWSER SDK ACCEPTANCE PASSED',
    `scenario=${scenario}`,
    `cspHeaderStrict=${cspHeaderStrict}`,
    'cspViolations=0',
    'iframeSandbox=allow-scripts allow-same-origin allow-forms',
    'chatStyleSheetAdopted=true',
    `sdkRun=${started.runId}`,
    `chatRun=${chatRun.runId}`,
    `iframeRun=${frameRun.runId}`,
    `sdkEvents=${JSON.stringify(counts)}`,
    `lastSequence=${lastSequence}`,
    `eventsAfterFiltered=true`,
    `eventsTypeFiltered=true`,
    `eventsLimitFiltered=true`,
    `eventsPageCursor=true`,
    `eventsAutoPaginated=true`,
    `sessionsIterated=true`,
    `runsIterated=true`,
    `ownedRunsIterated=true`,
    `streamEventsTypeFiltered=true`,
    `streamEventsTypeUnknownClosed=true`,
    `sseErrorNegotiation=true`,
    `approvalStatusFiltered=true`,
    `approvalToolNameFiltered=true`,
    `approvalLimitFiltered=true`,
    `approvalsPageCursor=true`,
    `approvalDetailMissing404=true`,
    `sessionsListed=true`,
    `sessionsTitleFiltered=true`,
    `sessionsTitleInvalidRejected=true`,
    `sessionsUpdatedAfterFiltered=true`,
    `sessionsUpdatedBeforeFiltered=true`,
    `runsListed=true`,
    `runsStatusFiltered=true`,
    `runsCreatedAfterFiltered=true`,
    `runsCreatedBeforeFiltered=true`,
    `ownedRunsListed=true`,
    `sdkRenamed=true`,
    `chatRenamed=true`,
    `chatSendReturnedRun=true`,
    `chatIdentityGetters=true`,
    `chatIdempotencyReplayed=true`,
    `chatIsSendingState=true`,
    `imeEnterGuarded=true`,
    `a11ySemantics=true`,
    `axTreeSemantics=${window.__agentxAxTreeVerified === true ? 'true' : 'dom-only'}`,
    `resizeReported=true`,
    `hostHelperResize=true`,
    `theme=${themeBg}`,
    `reply=${finalRun.reply}`,
  ].join('\n'));
} catch (error) {
  document.querySelector('agentx-chat')?.remove();
  report('failed', `BROWSER SDK ACCEPTANCE FAILED: ${error?.message || 'unknown error'}`);
}
