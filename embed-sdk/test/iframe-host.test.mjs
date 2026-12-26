import { test } from 'node:test';
import assert from 'node:assert/strict';
import { JSDOM } from 'jsdom';
import {
  AgentXFrameConfigError,
  attachAgentXFrame,
} from '../agentx-frame-host.mjs';

test('attachAgentXFrame sets a validated fragment and applies resize messages', () => {
  const token = 'test-frame-token-123';
  const dom = new JSDOM('<!doctype html><body></body>', {
    url: 'https://host.example/page',
  });
  const iframe = dom.window.document.createElement('iframe');
  dom.window.document.body.append(iframe);
  const cleanup = attachAgentXFrame(iframe, {
    baseUrl: 'https://agentx.example/api/',
    token,
    title: 'Support',
    sessionId: 'sess_one',
    theme: 'dark',
    frameUrl: '/embed/agentx-frame.html',
    frameOrigin: 'https://frame.example',
    maxHeight: 400,
  });

  const src = iframe.getAttribute('src');
  assert.ok(src.startsWith('/embed/agentx-frame.html#'));
  const fragment = new URLSearchParams(src.slice(src.indexOf('#') + 1));
  assert.equal(fragment.get('base-url'), 'https://agentx.example/api');
  assert.equal(fragment.get('token'), token);
  assert.equal(fragment.get('title'), 'Support');
  assert.equal(fragment.get('session-id'), 'sess_one');
  assert.equal(fragment.get('theme'), 'dark');

  dom.window.dispatchEvent(new dom.window.MessageEvent('message', {
    source: iframe.contentWindow,
    origin: 'https://frame.example',
    data: { type: 'agentx-frame:resize', height: 321 },
  }));
  assert.equal(iframe.style.height, '321px');

  dom.window.dispatchEvent(new dom.window.MessageEvent('message', {
    source: iframe.contentWindow,
    origin: 'https://frame.example',
    data: { type: 'agentx-frame:resize', height: 999 },
  }));
  assert.equal(iframe.style.height, '400px');

  dom.window.dispatchEvent(new dom.window.MessageEvent('message', {
    source: iframe.contentWindow,
    origin: 'https://frame.example',
    data: { type: 'agentx-frame:resize', height: -1 },
  }));
  dom.window.dispatchEvent(new dom.window.MessageEvent('message', {
    source: dom.window,
    origin: 'https://frame.example',
    data: { type: 'agentx-frame:resize', height: 444 },
  }));
  dom.window.dispatchEvent(new dom.window.MessageEvent('message', {
    source: iframe.contentWindow,
    origin: 'https://other.example',
    data: { type: 'agentx-frame:resize', height: 455 },
  }));
  assert.equal(iframe.style.height, '400px');

  cleanup();
  dom.window.dispatchEvent(new dom.window.MessageEvent('message', {
    source: iframe.contentWindow,
    origin: 'https://frame.example',
    data: { type: 'agentx-frame:resize', height: 500 },
  }));
  assert.equal(iframe.style.height, '400px');
});

test('attachAgentXFrame rejects invalid config before setting src', () => {
  const token = 'test-frame-token-123';
  const dom = new JSDOM('<!doctype html><body></body>');
  const iframe = dom.window.document.createElement('iframe');
  assert.throws(
    () => attachAgentXFrame(iframe, {
      baseUrl: 'javascript:alert(1)',
      token,
    }),
    (error) => error instanceof AgentXFrameConfigError
      && !error.message.includes(token),
  );
  assert.equal(iframe.hasAttribute('src'), false);
  assert.throws(
    () => attachAgentXFrame(iframe, {
      baseUrl: 'https://agentx.example',
      token,
      maxHeight: 0,
    }),
    (error) => error instanceof AgentXFrameConfigError
      && !error.message.includes(token),
  );
  assert.equal(iframe.hasAttribute('src'), false);
  assert.throws(() => attachAgentXFrame(null, {}), /iframe element/);
});
