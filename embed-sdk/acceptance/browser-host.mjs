/**
 * Real headless-browser acceptance for the embed SDK and <agentx-chat>.
 *
 * The Node harness issues a short-lived embed token, serves only the static
 * SDK assets on a loopback origin, opens a throwaway browser profile, and
 * checks the result marker in the dumped DOM. The token is passed in the URL
 * fragment, cleared by the page before API calls, and never printed.
 *
 * Environment:
 *   AGENTX_BASE_URL / AGENTX_ACCEPTANCE_ADMIN_KEY
 *   AGENTX_ACCEPTANCE_MESSAGE / AGENTX_EXPECTED_REPLY
 *   AGENTX_BROWSER_PORT / AGENTX_BROWSER_PATH
 *   AGENTX_BROWSER_TIMEOUT_MS (optional, default 60000)
 */

import http from 'node:http';
import { readFile, mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';

const here = path.dirname(fileURLToPath(import.meta.url));
const sdkRoot = path.resolve(here, '..');
const baseUrl = process.env.AGENTX_BASE_URL;
const adminKey = process.env.AGENTX_ACCEPTANCE_ADMIN_KEY;
const message = process.env.AGENTX_ACCEPTANCE_MESSAGE || 'hello browser sdk';
const expectedReply = process.env.AGENTX_EXPECTED_REPLY || `AgentX echo: ${message}`;
const browserPath = process.env.AGENTX_BROWSER_PATH;
const browserPort = Number(process.env.AGENTX_BROWSER_PORT);
const timeoutMs = Number(process.env.AGENTX_BROWSER_TIMEOUT_MS || 60_000);

if (!baseUrl || !adminKey) {
  throw new Error('AGENTX_BASE_URL and AGENTX_ACCEPTANCE_ADMIN_KEY are required');
}
if (!browserPath) throw new Error('AGENTX_BROWSER_PATH is required');
if (!Number.isInteger(browserPort) || browserPort < 1 || browserPort > 65535) {
  throw new Error('AGENTX_BROWSER_PORT must be a valid port');
}

const tokenResponse = await fetch(`${baseUrl.replace(/\/+$/, '')}/v1/embed-tokens`, {
  method: 'POST',
  headers: {
    'Content-Type': 'application/json',
    'X-AgentX-Admin-Key': adminKey,
  },
  body: JSON.stringify({
    tenantId: 'tenant-embed-sdk-browser',
    workspaceId: 'workspace-1',
    externalUserId: 'browser-host',
    agentId: 'agent-1',
    ttlSeconds: 300,
  }),
  signal: AbortSignal.timeout(10_000),
});
if (!tokenResponse.ok) {
  throw new Error(`embed token issuance failed (HTTP ${tokenResponse.status})`);
}
const issued = await tokenResponse.json();
if (!issued?.token) throw new Error('embed token response did not contain a token');

const assets = new Map([
  ['/', { type: 'text/html; charset=utf-8', file: path.join(sdkRoot, 'acceptance', 'browser-host.html') }],
  ['/browser-host.html', { type: 'text/html; charset=utf-8', file: path.join(sdkRoot, 'acceptance', 'browser-host.html') }],
  ['/agentx-frame.html', { type: 'text/html; charset=utf-8', file: path.join(sdkRoot, 'agentx-frame.html') }],
  ['/agentx-frame-config.mjs', { type: 'text/javascript; charset=utf-8', file: path.join(sdkRoot, 'agentx-frame-config.mjs') }],
  ['/agentx-frame-host.mjs', { type: 'text/javascript; charset=utf-8', file: path.join(sdkRoot, 'agentx-frame-host.mjs') }],
  ['/agentx-embed.mjs', { type: 'text/javascript; charset=utf-8', file: path.join(sdkRoot, 'agentx-embed.mjs') }],
  ['/agentx-chat.mjs', { type: 'text/javascript; charset=utf-8', file: path.join(sdkRoot, 'agentx-chat.mjs') }],
]);
const staticServer = http.createServer(async (request, response) => {
  try {
    const url = new URL(request.url, 'http://127.0.0.1');
    const asset = request.method === 'GET' ? assets.get(url.pathname) : null;
    if (!asset) {
      response.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      response.end('not found');
      return;
    }
    const content = await readFile(asset.file);
    response.writeHead(200, {
      'Content-Type': asset.type,
      'Cache-Control': 'no-store',
      'X-Content-Type-Options': 'nosniff',
    });
    response.end(content);
  } catch {
    response.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
    response.end('static asset read failed');
  }
});
await new Promise((resolve, reject) => {
  staticServer.once('error', reject);
  staticServer.listen(browserPort, '127.0.0.1', resolve);
});

const origin = `http://127.0.0.1:${browserPort}`;
const fragment = new URLSearchParams({
  baseUrl,
  token: issued.token,
  message,
  expectedReply,
}).toString();
const pageUrl = `${origin}/browser-host.html#${fragment}`;
const profile = await mkdtemp(path.join(os.tmpdir(), 'agentx-browser-acceptance-'));
let browser = null;
let cdpSocket = null;
let nextCommandId = 1;
const pendingCommands = new Map();
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function cdp(method, params = {}) {
  if (!cdpSocket || cdpSocket.readyState !== 1) {
    return Promise.reject(new Error('browser debugging socket is not open'));
  }
  return new Promise((resolve, reject) => {
    const id = nextCommandId++;
    pendingCommands.set(id, { resolve, reject });
    try {
      cdpSocket.send(JSON.stringify({ id, method, params }));
    } catch {
      pendingCommands.delete(id);
      reject(new Error('browser debugging send failed'));
    }
  });
}

async function waitForDebuggingPort(deadline) {
  const file = path.join(profile, 'DevToolsActivePort');
  while (Date.now() < deadline) {
    try {
      const text = await readFile(file, 'utf8');
      const port = Number(text.split(/\r?\n/)[0]);
      if (Number.isInteger(port) && port > 0) return port;
    } catch {
      // The throwaway browser is still starting.
    }
    await sleep(100);
  }
  throw new Error('browser debugging port did not appear');
}

async function runBrowser() {
  const args = [
    '--headless=new',
    '--no-sandbox',
    '--disable-gpu',
    '--no-first-run',
    '--no-default-browser-check',
    '--disable-extensions',
    '--disable-background-networking',
    '--no-proxy-server',
    '--remote-debugging-port=0',
    `--user-data-dir=${profile}`,
    pageUrl,
  ];
  browser = spawn(browserPath, args, { windowsHide: true, stdio: 'ignore' });
  browser.on('error', () => {});
  const deadline = Date.now() + timeoutMs;
  const debuggingPort = await waitForDebuggingPort(deadline);

  let target = null;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(`http://127.0.0.1:${debuggingPort}/json/list`);
      if (response.ok) {
        const targets = await response.json();
        target = targets.find((candidate) => candidate.type === 'page'
          && typeof candidate.webSocketDebuggerUrl === 'string');
        if (target) break;
      }
    } catch {
      // The debugging endpoint may still be starting.
    }
    await sleep(100);
  }
  if (!target) throw new Error('browser page target did not appear');

  cdpSocket = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    cdpSocket.addEventListener('open', resolve, { once: true });
    cdpSocket.addEventListener(
      'error', () => reject(new Error('browser debugging socket failed')), { once: true });
  });
  cdpSocket.addEventListener('message', (event) => {
    let message;
    try {
      message = JSON.parse(String(event.data));
    } catch {
      return;
    }
    if (!message.id || !pendingCommands.has(message.id)) return;
    const pending = pendingCommands.get(message.id);
    pendingCommands.delete(message.id);
    if (message.error) pending.reject(new Error('browser debugging command failed'));
    else pending.resolve(message.result);
  });

  const expression = "(() => { const el = document.getElementById('acceptance-result');"
    + " return el ? { status: el.dataset.status, text: el.textContent,"
    + " a11yReady: window.__agentxA11yReady === true } : null; })()";
  let a11yChecked = false;
  while (Date.now() < deadline) {
    const evaluated = await cdp('Runtime.evaluate', {
      expression, returnByValue: true,
    });
    const value = evaluated?.result?.value;
    if (value && value.a11yReady && !a11yChecked) {
      a11yChecked = true;
      let ok = false;
      try {
        await cdp('Accessibility.enable');
        const tree = await cdp('Accessibility.getFullAXTree');
        const nodes = Array.isArray(tree?.nodes) ? tree.nodes : [];
        const hasRole = (role) => nodes.some((node) => node.role?.value === role);
        const hasNamed = (role, name) => nodes.some((node) =>
          node.role?.value === role && node.name?.value === name);
        ok = hasNamed('region', 'Browser acceptance')
          && hasRole('log')
          && hasRole('status')
          && hasNamed('textbox', 'Message')
          && hasNamed('button', 'Send')
          && hasNamed('button', 'New');
      } catch {
        // A failed tree query is reported as a failed browser acceptance.
      }
      await cdp('Runtime.evaluate', {
        expression: `window.__agentxA11yContinue && window.__agentxA11yContinue(${ok ? 'true' : 'false'})`,
        returnByValue: true,
      });
      continue;
    }
    if (value && (value.status === 'passed' || value.status === 'failed')) {
      return value;
    }
    await sleep(250);
  }
  throw new Error('headless browser acceptance timed out');
}

try {
  const result = await runBrowser();
  const text = String(result.text || '');
  if (text.includes(issued.token) || text.includes(adminKey)) {
    throw new Error('browser result contained a sensitive value');
  }
  if (result.status !== 'passed' || !text.includes('BROWSER SDK ACCEPTANCE PASSED')) {
    if (text) console.error(text.split('\n')[0]);
    throw new Error('headless browser acceptance failed');
  }
  console.log(text.trim());
console.log(`browser=${process.platform === 'win32' ? 'headless-windows' : 'headless'}`);
console.log(`browserName=${process.env.AGENTX_BROWSER_NAME || 'unknown'}`);
} finally {
  if (cdpSocket && cdpSocket.readyState === 1) {
    try {
      await Promise.race([cdp('Browser.close'), sleep(1000)]);
    } catch {
      // Fall through to process cleanup.
    }
    try { cdpSocket.close(); } catch { /* ignore */ }
  }
  if (browser && browser.exitCode === null) {
    await Promise.race([
      new Promise((resolve) => browser.once('close', resolve)),
      sleep(2000),
    ]);
    if (browser.exitCode === null) browser.kill();
  }
  await new Promise((resolve) => staticServer.close(resolve));
  for (let attempt = 0; attempt < 5; attempt++) {
    try {
      await rm(profile, { recursive: true, force: true });
      break;
    } catch {
      await sleep(200);
    }
  }
}
