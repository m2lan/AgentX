import { test } from 'node:test';
import assert from 'node:assert/strict';
import { JSDOM } from 'jsdom';

const dom = new JSDOM('<!doctype html><html><body></body></html>', {
  url: 'https://host.example/',
});
globalThis.window = dom.window;
globalThis.document = dom.window.document;
globalThis.HTMLElement = dom.window.HTMLElement;
globalThis.customElements = dom.window.customElements;
globalThis.Event = dom.window.Event;
globalThis.CustomEvent = dom.window.CustomEvent;

const { AGENTX_CHAT_TAG, AGENTX_CHAT_STYLES } = await import('../agentx-chat.mjs');

const EVENTS = [
  { runId: 'run_chat', sequence: 1, type: 'run.started' },
  { runId: 'run_chat', sequence: 2, type: 'message.delta', text: 'AgentX ' },
  { runId: 'run_chat', sequence: 3, type: 'message.delta', text: 'echo: hello' },
  { runId: 'run_chat', sequence: 4, type: 'run.completed' },
];

function jsonResponse(status, body) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function fakeTransport({ failSession = false } = {}) {
  const requests = [];
  globalThis.fetch = async (input, init = {}) => {
    const url = new URL(String(input));
    requests.push({
      method: init.method || 'GET',
      path: url.pathname,
      authorization: init.headers?.Authorization,
      headers: init.headers,
      body: init.body,
      signal: init.signal,
    });
    if (url.pathname === '/v1/sessions') {
      return failSession
        ? jsonResponse(429, {
          code: 'too_many_requests',
          message: 'Run token quota exceeded',
        })
        : jsonResponse(200, { sessionId: 'sess_chat' });
    }
    const runMatch = url.pathname.match(/^\/v1\/sessions\/([^/]+)\/runs$/);
    if (runMatch) {
      return jsonResponse(202, {
        runId: 'run_chat',
        sessionId: decodeURIComponent(runMatch[1]),
        status: 'queued',
      });
    }
    const renameMatch = url.pathname.match(/^\/v1\/sessions\/([^/]+)\/rename$/);
    if (renameMatch) {
      const body = JSON.parse(init.body || '{}');
      return jsonResponse(200, {
        sessionId: decodeURIComponent(renameMatch[1]),
        title: String(body.title || '').trim(),
      });
    }
    if (url.pathname === '/v1/runs/run_chat/events/stream') {
      const sse = EVENTS.map((event) =>
        `id: ${event.sequence}\ndata: ${JSON.stringify(event)}\n\n`).join('');
      return new Response(sse, {
        status: 200,
        headers: { 'Content-Type': 'text/event-stream' },
      });
    }
    if (url.pathname === '/v1/runs/run_chat') {
      return jsonResponse(200, {
        runId: 'run_chat',
        sessionId: 'sess_chat',
        status: 'succeeded',
        reply: 'AgentX echo: hello',
        error: null,
        citations: [{
          documentId: 'doc-1',
          documentName: 'Orders.md',
          chunkId: 'chunk-1',
          parentChunkId: null,
          headingPath: 'Orders > Status',
          locator: 'line:10-12',
          excerpt: '<img src=x onerror=alert(1)>',
        }],
      });
    }
    if (url.pathname === '/v1/runs/run_chat/events') {
      return jsonResponse(200, EVENTS);
    }
    return jsonResponse(404, { code: 'not_found', message: 'not found' });
  };
  return requests;
}

function mount() {
  const element = document.createElement(AGENTX_CHAT_TAG);
  element.setAttribute('base-url', 'https://agentx.example');
  element.setAttribute('token', 'embed-token');
  document.body.append(element);
  return element;
}

function submit(element, message) {
  const textarea = element.shadowRoot.querySelector('textarea');
  textarea.value = message;
  const form = element.shadowRoot.querySelector('form');
  form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
}

test('Web Component creates a session, streams text into a bubble and emits events', async () => {
  const requests = fakeTransport();
  const element = mount();
  const completed = new Promise((resolve) => {
    element.addEventListener('agentx-run-complete', (event) => resolve(event.detail), {
      once: true,
    });
  });
  const seenEvents = [];
  const messages = element.shadowRoot.querySelector('.messages');
  let scrollTop = 0;
  Object.defineProperty(messages, 'scrollHeight', { configurable: true, get: () => 500 });
  Object.defineProperty(messages, 'scrollTop', {
    configurable: true,
    get: () => scrollTop,
    set: (value) => { scrollTop = value; },
  });
  element.addEventListener('agentx-event', (event) => {
    seenEvents.push(event.detail.type);
    messages.scrollTop = 0;
  });
  await assert.rejects(element.renameSession('too early'), /No active session/);

  const pending = element.sendMessage('hello', { idempotencyKey: 'chat-idem-1' });
  assert.equal(element.isSending, true);
  assert.equal(element.runId, null);
  assert.equal(element.shadowRoot.querySelector('.cancel').disabled, true);
  const [run, returnedRun] = await Promise.all([completed, pending]);
  assert.deepEqual(returnedRun, run);
  assert.equal(element.isSending, false);
  const renamed = await element.renameSession('  New title  ');

  assert.equal(run.status, 'succeeded');
  assert.equal(run.reply, 'AgentX echo: hello');
  assert.equal(renamed.sessionId, 'sess_chat');
  assert.equal(renamed.title, 'New title');
  const renameRequest = requests.find(
    (request) => request.path === '/v1/sessions/sess_chat/rename');
  assert.ok(renameRequest);
  assert.equal(renameRequest.method, 'POST');
  assert.equal(renameRequest.authorization, 'Bearer embed-token');
  assert.deepEqual(JSON.parse(renameRequest.body), { title: '  New title  ' });
  assert.equal(
    element.shadowRoot.querySelector('.bubble.assistant').textContent,
    'AgentX echo: hello',
  );
  assert.equal(element.shadowRoot.querySelector('.status').textContent, 'Done');
  const citations = element.shadowRoot.querySelector('[data-agentx-citations]');
  assert.ok(citations);
  assert.ok(citations.textContent.includes('Orders.md'));
  assert.ok(citations.textContent.includes('line:10-12'));
  assert.ok(citations.textContent.includes('<img src=x onerror=alert(1)>'));
  assert.equal(citations.querySelector('img'), null);
  assert.equal(messages.scrollTop, 500);
  assert.deepEqual(seenEvents, ['run.started', 'message.delta', 'message.delta', 'run.completed']);
  assert.equal(requests[0].authorization, 'Bearer embed-token');
  assert.equal(requests[0].method, 'POST');
  const startRequest = requests.find(
    (request) => request.path === '/v1/sessions/sess_chat/runs');
  assert.equal(startRequest.headers['Idempotency-Key'], 'chat-idem-1');
  assert.ok(requests[0].signal instanceof AbortSignal);
  const messageRequests = requests.filter(
    (request) => request.path !== '/v1/sessions/sess_chat/rename');
  assert.ok(messageRequests.length >= 4);
  assert.ok(messageRequests.every((request) => request.signal === requests[0].signal));
  assert.ok(requests.every((request) =>
    request.authorization === 'Bearer embed-token' || request.path.endsWith('/events/stream')));
  assert.equal(element.shadowRoot.textContent.includes('embed-token'), false);
  assert.equal(element.isSending, false);
  assert.equal(messageRequests[0].signal.aborted, true);
  element.remove();
});

test('Web Component shows a safe error bubble and emits agentx-error for a 429', async () => {
  fakeTransport({ failSession: true });
  const element = mount();
  const errorEvent = new Promise((resolve) => {
    element.addEventListener('agentx-error', (event) => resolve(event.detail), {
      once: true,
    });
  });

  const pending = element.sendMessage('hello');
  const [error, result] = await Promise.all([errorEvent, pending]);
  assert.equal(result, null);
  assert.equal(element.isSending, false);

  assert.equal(error.code, 'too_many_requests');
  assert.equal(error.status, 429);
  assert.equal(error.message, 'Run token quota exceeded');
  assert.equal(
    element.shadowRoot.querySelector('.bubble.error').textContent,
    'Run token quota exceeded',
  );
  assert.equal(
    element.shadowRoot.querySelector('.bubble.error').getAttribute('role'),
    'alert',
  );
  assert.equal(
    element.shadowRoot.querySelector('.status').textContent,
    'Run token quota exceeded',
  );
  assert.equal(element.shadowRoot.textContent.includes('embed-token'), false);
  element.remove();
});

test('theme attribute exposes dark/auto CSS skin variables and is observed', () => {
  const element = document.createElement(AGENTX_CHAT_TAG);
  element.setAttribute('theme', 'dark');
  document.body.append(element);

  const style = AGENTX_CHAT_STYLES;
  assert.ok(element.constructor.observedAttributes.includes('theme'));
  assert.ok(style.includes(':host([theme="dark"])'));
  assert.ok(style.includes(':host([theme="auto"])'));
  assert.ok(style.includes('prefers-color-scheme: dark'));
  assert.ok(style.includes('--agentx-chat-bg'));
  assert.ok(style.includes('--agentx-chat-user-bg'));
  assert.equal(element.shadowRoot.textContent.includes('embed-token'), false);
  element.remove();
});

test('session-id attribute resumes an owned session and newSession clears it', async () => {
  const requests = fakeTransport();
  const element = mount();
  element.setAttribute('session-id', '  sess_resume  ');
  const completed = new Promise((resolve) => {
    element.addEventListener('agentx-run-complete', (event) => resolve(event.detail), {
      once: true,
    });
  });
  const started = new Promise((resolve) => {
    element.addEventListener('agentx-run-started', (event) => resolve(event.detail), {
      once: true,
    });
  });

  submit(element, 'resume');
  const run = await completed;
  const startedDetail = await started;

  assert.equal(run.status, 'succeeded');
  assert.equal(startedDetail.sessionId, 'sess_resume');
  assert.equal(requests[0].path, '/v1/sessions/sess_resume/runs');
  assert.equal(requests.some((request) => request.method === 'POST'
    && request.path === '/v1/sessions'), false);
  assert.equal(element.sessionId, 'sess_resume');
  assert.equal(element.runId, run.runId);
  assert.ok(element.constructor.observedAttributes.includes('session-id'));
  assert.equal(element.shadowRoot.textContent.includes('embed-token'), false);

  element.newSession();
  assert.equal(element.hasAttribute('session-id'), false);
  assert.equal(element.sessionId, null);
  assert.equal(element.runId, null);
  element.remove();
});

test('chat exposes accessible region/log/status semantics and aria-busy transitions', async () => {
  fakeTransport();
  const element = mount();
  const root = element.shadowRoot.querySelector('.chat');
  const messages = element.shadowRoot.querySelector('.messages');
  const status = element.shadowRoot.querySelector('.status');
  const titleId = root.getAttribute('aria-labelledby');

  assert.equal(root.getAttribute('role'), 'region');
  assert.equal(element.shadowRoot.getElementById(titleId).textContent, 'AgentX');
  assert.equal(messages.getAttribute('role'), 'log');
  assert.equal(messages.getAttribute('aria-live'), 'polite');
  assert.equal(messages.getAttribute('aria-relevant'), 'additions text');
  assert.equal(status.getAttribute('role'), 'status');
  assert.equal(element.shadowRoot.querySelector('textarea').getAttribute('aria-label'), 'Message');
  assert.equal(
    element.shadowRoot.querySelector('.actions').getAttribute('aria-label'),
    'Message actions',
  );
  assert.equal(root.getAttribute('aria-busy'), 'false');
  assert.ok(AGENTX_CHAT_STYLES.includes(':focus-visible'));

  const completed = new Promise((resolve) => {
    element.addEventListener('agentx-run-complete', () => resolve(), { once: true });
  });
  submit(element, 'hello');
  assert.equal(root.getAttribute('aria-busy'), 'true');
  await completed;
  assert.equal(root.getAttribute('aria-busy'), 'false');
  element.remove();
});

test('Escape cancels a sending run and is advertised on the message input', async () => {
  fakeTransport();
  const element = mount();
  const textarea = element.shadowRoot.querySelector('textarea');
  assert.equal(textarea.getAttribute('aria-keyshortcuts'), 'Escape');
  const cancelled = [];
  const cancellation = { runId: 'run_chat', status: 'cancelled' };
  const cancelButton = element.shadowRoot.querySelector('.cancel');
  element._sending = true;
  element._runId = null;
  element._client = {
    cancelRun: async (runId) => {
      cancelled.push(runId);
      return cancellation;
    },
  };
  element._setBusy(true);
  assert.equal(cancelButton.disabled, true);
  assert.equal(await element.cancel(), null);
  element._runId = 'run_chat';
  element._setBusy(true);
  assert.equal(cancelButton.disabled, false);

  const event = new dom.window.KeyboardEvent('keydown', {
    key: 'Escape', bubbles: true, cancelable: true,
  });
  textarea.dispatchEvent(event);
  await Promise.resolve();
  assert.equal(event.defaultPrevented, true);
  assert.deepEqual(cancelled, ['run_chat']);
  assert.equal(element.shadowRoot.querySelector('.status').textContent, 'Cancelling…');
  assert.deepEqual(await element.cancel(), cancellation);
  assert.deepEqual(cancelled, ['run_chat', 'run_chat']);
  element._sending = false;
  assert.equal(await element.cancel(), null);
  element.remove();
});

test('Enter while an IME composition is active does not submit the message', () => {
  const element = mount();
  const textarea = element.shadowRoot.querySelector('textarea');
  let sends = 0;
  element.sendMessage = async () => {
    sends += 1;
  };

  const composing = new dom.window.KeyboardEvent('keydown', {
    key: 'Enter', isComposing: true, bubbles: true, cancelable: true,
  });
  textarea.dispatchEvent(composing);
  assert.equal(composing.defaultPrevented, false);
  assert.equal(sends, 0);

  const enter = new dom.window.KeyboardEvent('keydown', {
    key: 'Enter', bubbles: true, cancelable: true,
  });
  textarea.dispatchEvent(enter);
  assert.equal(enter.defaultPrevented, true);
  assert.equal(sends, 1);
  element.remove();
});

test('Shadow DOM styles use a constructable stylesheet with no inline style element', () => {
  fakeTransport();
  const element = mount();
  assert.equal(element.shadowRoot.querySelector('style'), null);
  assert.equal(element.shadowRoot.innerHTML.includes('<style'), false);
  assert.equal(element.shadowRoot.adoptedStyleSheets.length, 1);
  assert.equal(element.shadowRoot.adoptedStyleSheets[0].cssRules.length > 0, true);
  assert.ok(AGENTX_CHAT_STYLES.includes(':host([theme="dark"])'));
  assert.ok(AGENTX_CHAT_STYLES.includes(':focus-visible'));
  element.remove();
});

test('keyboard navigation: Shift+Enter does not send, Enter in the composer sends, buttons do not', () => {
  fakeTransport();
  const element = mount();
  const textarea = element.shadowRoot.querySelector('textarea');
  let sends = 0;
  element.sendMessage = async () => {
    sends += 1;
  };
  const order = Array.from(
    element.shadowRoot.querySelectorAll('button, textarea')).map(
    (node) => node.className || node.tagName.toLowerCase());
  assert.deepEqual(order, ['new', 'textarea', 'cancel', 'send']);

  textarea.value = 'first line';
  const shiftEnter = new dom.window.KeyboardEvent('keydown', {
    key: 'Enter', shiftKey: true, bubbles: true, cancelable: true,
  });
  textarea.dispatchEvent(shiftEnter);
  assert.equal(shiftEnter.defaultPrevented, false);
  assert.equal(sends, 0);

  const sendButton = element.shadowRoot.querySelector('.send');
  const buttonEnter = new dom.window.KeyboardEvent('keydown', {
    key: 'Enter', bubbles: true, cancelable: true,
  });
  sendButton.dispatchEvent(buttonEnter);
  assert.equal(buttonEnter.defaultPrevented, false);
  assert.equal(sends, 0);

  const enter = new dom.window.KeyboardEvent('keydown', {
    key: 'Enter', bubbles: true, cancelable: true,
  });
  textarea.dispatchEvent(enter);
  assert.equal(enter.defaultPrevented, true);
  assert.equal(sends, 1);
  element.remove();
});

test('keyboard: committing an IME composition with keyCode 229 does not send or cancel', async () => {
  fakeTransport();
  const element = mount();
  const textarea = element.shadowRoot.querySelector('textarea');
  let sends = 0;
  element.sendMessage = async () => {
    sends += 1;
  };
  const legacyEnter = new dom.window.KeyboardEvent('keydown', {
    key: 'Enter', bubbles: true, cancelable: true,
  });
  Object.defineProperty(legacyEnter, 'keyCode', { value: 229 });
  textarea.dispatchEvent(legacyEnter);
  assert.equal(legacyEnter.defaultPrevented, false);
  assert.equal(sends, 0);

  const cancelled = [];
  element._sending = true;
  element._runId = 'run_chat';
  element._client = {
    cancelRun: async (runId) => {
      cancelled.push(runId);
      return { runId, status: 'cancelled' };
    },
  };
  const legacyEscape = new dom.window.KeyboardEvent('keydown', {
    key: 'Escape', bubbles: true, cancelable: true,
  });
  Object.defineProperty(legacyEscape, 'keyCode', { value: 229 });
  textarea.dispatchEvent(legacyEscape);
  await Promise.resolve();
  assert.equal(legacyEscape.defaultPrevented, false);
  assert.deepEqual(cancelled, []);
  element._sending = false;
  element.remove();
});

test('Escape cancels from any focused control, but not during an IME composition', async () => {
  fakeTransport();
  const element = mount();
  const cancelled = [];
  element._sending = true;
  element._runId = 'run_chat';
  element._client = {
    cancelRun: async (runId) => {
      cancelled.push(runId);
      return { runId, status: 'cancelled' };
    },
  };
  element._setBusy(true);
  const sendButton = element.shadowRoot.querySelector('.send');
  sendButton.focus();

  const composingEscape = new dom.window.KeyboardEvent('keydown', {
    key: 'Escape', isComposing: true, bubbles: true, cancelable: true,
  });
  sendButton.dispatchEvent(composingEscape);
  assert.equal(composingEscape.defaultPrevented, false);
  assert.deepEqual(cancelled, []);

  const escape = new dom.window.KeyboardEvent('keydown', {
    key: 'Escape', bubbles: true, cancelable: true,
  });
  sendButton.dispatchEvent(escape);
  await Promise.resolve();
  assert.equal(escape.defaultPrevented, true);
  assert.deepEqual(cancelled, ['run_chat']);
  assert.equal(element.shadowRoot.querySelector('.status').textContent, 'Cancelling…');
  element._sending = false;
  element.remove();
});

test('focus management: completing a send restores focus to the composer', async () => {
  fakeTransport();
  const element = mount();
  const textarea = element.shadowRoot.querySelector('textarea');
  const sendButton = element.shadowRoot.querySelector('.send');
  sendButton.focus();
  assert.equal(element.shadowRoot.activeElement, sendButton);

  await element.sendMessage('hello');
  assert.equal(element.shadowRoot.activeElement, textarea);
  element.remove();
});

test('focus management: a programmatic send does not steal focus from outside', async () => {
  fakeTransport();
  const element = mount();
  const outside = document.createElement('button');
  outside.textContent = 'Outside';
  document.body.append(outside);
  outside.focus();
  assert.equal(document.activeElement, outside);

  await element.sendMessage('hello');
  assert.equal(document.activeElement, outside);
  element.remove();
  outside.remove();
});

test('focus management: New moves focus to the composer and an error still restores it', async () => {
  fakeTransport({ failSession: true });
  const element = mount();
  const textarea = element.shadowRoot.querySelector('textarea');
  element.shadowRoot.querySelector('.new').click();
  assert.equal(element.shadowRoot.activeElement, textarea);

  const sendButton = element.shadowRoot.querySelector('.send');
  sendButton.focus();
  await element.sendMessage('hello');
  assert.equal(element.shadowRoot.activeElement, textarea);
  assert.equal(element.shadowRoot.querySelector('.bubble.error').getAttribute('role'), 'alert');
  element.remove();
});

test('ARIA role, aria-live and aria-label attributes stay exposed after title updates', () => {
  fakeTransport();
  const element = mount();
  const root = element.shadowRoot.querySelector('.chat');
  const titleId = root.getAttribute('aria-labelledby');
  const title = element.shadowRoot.getElementById(titleId);
  const messages = element.shadowRoot.querySelector('.messages');
  const status = element.shadowRoot.querySelector('.status');
  const textarea = element.shadowRoot.querySelector('textarea');
  const actions = element.shadowRoot.querySelector('.actions');

  assert.equal(root.getAttribute('role'), 'region');
  assert.ok(titleId);
  assert.equal(title.textContent, 'AgentX');
  assert.equal(messages.getAttribute('role'), 'log');
  assert.equal(messages.getAttribute('aria-live'), 'polite');
  assert.equal(messages.getAttribute('aria-relevant'), 'additions text');
  assert.equal(status.getAttribute('role'), 'status');
  assert.equal(status.getAttribute('aria-live'), 'polite');
  assert.equal(textarea.getAttribute('aria-label'), 'Message');
  assert.equal(textarea.getAttribute('aria-keyshortcuts'), 'Escape');
  assert.equal(actions.getAttribute('role'), 'group');
  assert.equal(actions.getAttribute('aria-label'), 'Message actions');

  element.setAttribute('title', 'Support chat');
  assert.equal(title.textContent, 'Support chat');
  assert.equal(element.shadowRoot.querySelector('.new').getAttribute('type'), 'button');
  assert.equal(element.shadowRoot.querySelector('.send').getAttribute('type'), 'submit');
  assert.equal(element.shadowRoot.querySelector('.cancel').hidden, true);
  element.remove();
});
