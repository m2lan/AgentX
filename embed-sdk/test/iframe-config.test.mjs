import { test } from 'node:test';
import assert from 'node:assert/strict';
import { AgentXFrameConfigError, parseFrameConfig } from '../agentx-frame-config.mjs';

test('parseFrameConfig reads base-url/token from a fragment and normalizes the base URL', () => {
  const hash = '#' + new URLSearchParams({
    'base-url': 'https://agentx.example.com/base/',
    token: 'embed.token-_value',
    title: 'Support',
  }).toString();
  assert.deepEqual(parseFrameConfig(hash), {
    baseUrl: 'https://agentx.example.com/base',
    token: 'embed.token-_value',
  });
});

test('parseFrameConfig rejects missing or unsafe values without echoing the token', () => {
  const token = 'secret-token-value';
  for (const hash of [
    '',
    '#token=' + token,
    '#' + new URLSearchParams({ 'base-url': 'http://127.0.0.1:8080' }).toString(),
    '#' + new URLSearchParams({ 'base-url': 'javascript:alert(1)', token }).toString(),
    '#' + new URLSearchParams({ 'base-url': '/relative', token }).toString(),
  ]) {
    assert.throws(
      () => parseFrameConfig(hash),
      (error) => error instanceof AgentXFrameConfigError
        && !error.message.includes(token),
    );
  }
  assert.throws(
    () => parseFrameConfig('#' + new URLSearchParams({
      'base-url': 'https://agentx.example.com',
      token: 'x'.repeat(8193),
    }).toString()),
    (error) => error instanceof AgentXFrameConfigError && /too long/.test(error.message),
  );
  assert.throws(
    () => parseFrameConfig('#' + new URLSearchParams({
      'base-url': 'https://agentx.example.com',
      token: 'abc\ndef',
    }).toString()),
    (error) => error instanceof AgentXFrameConfigError
      && /token must not contain line breaks/.test(error.message)
      && !error.message.includes('abc\ndef'),
  );
  for (const [baseUrl, pattern] of [
    ['https://user:pw@agentx.example.com', /must not include credentials/],
    ['https://:pw@agentx.example.com', /must not include credentials/],
    ['https://agentx.example.com/?tenant=other', /must not include a query or fragment/],
    ['https://agentx.example.com/#fragment', /must not include a query or fragment/],
  ]) {
    assert.throws(
      () => parseFrameConfig('#' + new URLSearchParams({
        'base-url': baseUrl,
        token,
      }).toString()),
      (error) => error instanceof AgentXFrameConfigError
        && pattern.test(error.message)
        && !error.message.includes(token),
    );
  }
});

test('parseFrameConfig reads optional session-id and rejects an oversized value', () => {
  const hash = '#' + new URLSearchParams({
    'base-url': 'https://agentx.example.com/',
    token: 'embed.token-_value',
    'session-id': 'sess_iframe_1',
  }).toString();
  assert.equal(parseFrameConfig(hash).sessionId, 'sess_iframe_1');
  assert.equal('sessionId' in parseFrameConfig('#' + new URLSearchParams({
    'base-url': 'https://agentx.example.com/',
    token: 'embed.token-_value',
  }).toString()), false);
  assert.throws(
    () => parseFrameConfig('#' + new URLSearchParams({
      'base-url': 'https://agentx.example.com/',
      token: 'embed.token-_value',
      'session-id': 'x'.repeat(161),
    }).toString()),
    (error) => error instanceof AgentXFrameConfigError && /session-id is too long/.test(error.message),
  );
});

test('parseFrameConfig passes a bounded optional theme and rejects unknown values', () => {
  const base = {
    'base-url': 'https://agentx.example.com/',
    token: 'embed.token-_value',
  };
  const dark = '#' + new URLSearchParams({ ...base, theme: 'dark' }).toString();
  assert.equal(parseFrameConfig(dark).theme, 'dark');
  assert.equal('theme' in parseFrameConfig('#' + new URLSearchParams(base).toString()), false);
  assert.throws(
    () => parseFrameConfig('#' + new URLSearchParams({ ...base, theme: 'neon' }).toString()),
    (error) => error instanceof AgentXFrameConfigError && /theme must be/.test(error.message),
  );
});
