import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildStrictCsp } from '../acceptance/csp-policy.mjs';

const sdkRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = (name) => readFileSync(path.join(sdkRoot, name), 'utf8');

test('strict CSP header forbids unsafe-inline/unsafe-eval and only allows the API origin', () => {
  const policy = buildStrictCsp('http://127.0.0.1:43123');
  assert.equal(policy.includes('unsafe-inline'), false);
  assert.equal(policy.includes('unsafe-eval'), false);
  assert.equal(policy.includes('*'), false);
  for (const directive of [
    "default-src 'self'",
    "script-src 'self'",
    "style-src 'self'",
    "connect-src 'self' http://127.0.0.1:43123",
    "object-src 'none'",
    "base-uri 'none'",
    "form-action 'self'",
    "frame-ancestors 'self'",
  ]) {
    assert.ok(policy.includes(directive), `missing directive: ${directive}`);
  }
  assert.throws(() => buildStrictCsp('http://example.test/path'), TypeError);
  assert.throws(() => buildStrictCsp('javascript:alert(1)'), TypeError);
});

test('frame and acceptance pages contain no inline script, style or event handlers', () => {
  const pages = [
    ['agentx-frame.html', read('agentx-frame.html')],
    ['acceptance/browser-host.html', read('acceptance/browser-host.html')],
  ];
  for (const [name, html] of pages) {
    assert.equal(/<style\b/i.test(html), false, `${name} contains inline <style>`);
    assert.equal(
      /<script\b(?![^>]*\bsrc=)[^>]*>/i.test(html),
      false,
      `${name} contains an inline <script>`,
    );
    assert.equal(/\son[a-z]+\s*=/i.test(html), false, `${name} contains an inline handler`);
    assert.equal(/\sstyle\s*=/i.test(html), false, `${name} contains an inline style attribute`);
  }
  assert.match(
    read('agentx-frame.html'),
    /<link rel="stylesheet" href="\.\/agentx-frame\.css">/,
  );
  assert.match(
    read('agentx-frame.html'),
    /<script type="module" src="\.\/agentx-frame-main\.mjs"><\/script>/,
  );
  assert.match(
    read('acceptance/browser-host.html'),
    /<script type="module" src="\.\/csp-guard\.mjs"><\/script>/,
  );
  assert.match(
    read('acceptance/browser-host.html'),
    /<script type="module" src="\.\/browser-host-page\.mjs"><\/script>/,
  );
});

test('acceptance asserts zero securitypolicyviolation events and the iframe sandbox', () => {
  assert.match(read('acceptance/csp-guard.mjs'), /securitypolicyviolation/);
  assert.match(read('agentx-frame-main.mjs'), /securitypolicyviolation/);
  const page = read('acceptance/browser-host-page.mjs');
  assert.match(page, /cspViolations=0/);
  assert.match(page, /allow-scripts allow-same-origin allow-forms/);
  assert.match(page, /strict CSP response header was missing/);
  const harness = read('acceptance/browser-host.mjs');
  assert.match(harness, /import \{ buildStrictCsp \} from '\.\/csp-policy\.mjs'/);
  assert.match(harness, /headers\['Content-Security-Policy'\] = strictCsp/);
  assert.match(harness, /scenario === 'strict-csp'/);
});
