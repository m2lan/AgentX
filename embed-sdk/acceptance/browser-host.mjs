/**
 * Real headless-browser acceptance for the embed SDK and <agentx-chat>.
 *
 * The Node harness issues a short-lived embed token, serves only the static
 * SDK assets on a loopback origin, opens a throwaway browser profile, and
 * checks the result marker in the dumped DOM. The token is passed in the URL
 * fragment, cleared by the page before API calls, and never printed.
 *
 * Two scenarios run against the same assets:
 *   - baseline: no CSP response header (existing behavior);
 *   - strict-csp: every response carries a strict Content-Security-Policy
 *     without 'unsafe-inline'/'unsafe-eval', and the pages assert that zero
 *     securitypolicyviolation events fired in the host page and the iframe.
 *
 * Chromium-compatible browsers are driven over CDP. Firefox is driven over
 * its built-in Marionette protocol (no geckodriver or npm dependency needed).
 *
 * Environment:
 *   AGENTX_BASE_URL / AGENTX_ACCEPTANCE_ADMIN_KEY
 *   AGENTX_BROWSER_BASE_URL (API base URL the browser can reach; defaults to
 *     AGENTX_BASE_URL; the Docker Firefox path sets this to host.docker.internal)
 *   AGENTX_BROWSER_IN_CONTAINER (1 runs Firefox via `docker run` with the
 *     throwaway profile bind-mounted and Marionette published on a host port)
 *   AGENTX_BROWSER_IMAGE (Firefox image used when AGENTX_BROWSER_IN_CONTAINER=1)
 *   AGENTX_ACCEPTANCE_MESSAGE / AGENTX_EXPECTED_REPLY
 *   AGENTX_BROWSER_PORT / AGENTX_BROWSER_PATH
 *   AGENTX_BROWSER_KIND (chromium|firefox; auto-detected from the executable)
 *   AGENTX_BROWSER_SCENARIOS (default: baseline,strict-csp)
 *   AGENTX_BROWSER_TIMEOUT_MS (optional, default 90000; per scenario)
 */

import http from 'node:http';
import net from 'node:net';
import { readFile, mkdtemp, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { buildStrictCsp } from './csp-policy.mjs';
import { createMarionetteClient, unwrapWebDriverValue } from './marionette.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const sdkRoot = path.resolve(here, '..');
const hostBaseUrl = process.env.AGENTX_BASE_URL;
const browserBaseUrl = process.env.AGENTX_BROWSER_BASE_URL || hostBaseUrl;
const adminKey = process.env.AGENTX_ACCEPTANCE_ADMIN_KEY;
const message = process.env.AGENTX_ACCEPTANCE_MESSAGE || 'hello browser sdk';
const expectedReply = process.env.AGENTX_EXPECTED_REPLY || `AgentX echo: ${message}`;
const browserPath = process.env.AGENTX_BROWSER_PATH;
const browserPort = Number(process.env.AGENTX_BROWSER_PORT);
const timeoutMs = Number(process.env.AGENTX_BROWSER_TIMEOUT_MS || 90_000);
const containerMode = process.env.AGENTX_BROWSER_IN_CONTAINER === '1';
const browserImage = (process.env.AGENTX_BROWSER_IMAGE || '').trim();
const browserRunId = (process.env.AGENTX_BROWSER_RUN_ID || '').trim();
const browserKind = (process.env.AGENTX_BROWSER_KIND || '').trim().toLowerCase()
  || (/firefox/i.test(path.basename(browserPath || '')) ? 'firefox' : 'chromium');
const scenarios = (process.env.AGENTX_BROWSER_SCENARIOS || 'baseline,strict-csp')
  .split(',').map((value) => value.trim()).filter(Boolean);

if (!hostBaseUrl || !browserBaseUrl || !adminKey) {
  throw new Error('AGENTX_BASE_URL and AGENTX_ACCEPTANCE_ADMIN_KEY are required');
}
if (!browserPath) throw new Error('AGENTX_BROWSER_PATH is required');
if (!Number.isInteger(browserPort) || browserPort < 1 || browserPort > 65535) {
  throw new Error('AGENTX_BROWSER_PORT must be a valid port');
}
if (!['chromium', 'firefox'].includes(browserKind)) {
  throw new Error('AGENTX_BROWSER_KIND must be chromium or firefox');
}
if (containerMode && browserKind !== 'firefox') {
  throw new Error('AGENTX_BROWSER_IN_CONTAINER is supported for Firefox only');
}
if (containerMode && !browserImage) {
  throw new Error('AGENTX_BROWSER_IMAGE is required when AGENTX_BROWSER_IN_CONTAINER=1');
}
try {
  new URL(browserBaseUrl);
} catch {
  throw new Error('AGENTX_BROWSER_BASE_URL must be an absolute URL');
}
if (!Number.isFinite(timeoutMs) || timeoutMs < 1000) {
  throw new Error('AGENTX_BROWSER_TIMEOUT_MS must be at least 1000');
}
for (const scenario of scenarios) {
  if (scenario !== 'baseline' && scenario !== 'strict-csp') {
    throw new Error(`unknown browser acceptance scenario: ${scenario}`);
  }
}
if (scenarios.length === 0) throw new Error('no browser acceptance scenarios configured');

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const apiOrigin = new URL(browserBaseUrl).origin;
const strictCsp = buildStrictCsp(apiOrigin);
let strictCspActive = false;

const tokenResponse = await fetch(`${hostBaseUrl.replace(/\/+$/, '')}/v1/embed-tokens`, {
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
    ttlSeconds: 600,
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
  ['/browser-host-page.mjs', { type: 'text/javascript; charset=utf-8', file: path.join(sdkRoot, 'acceptance', 'browser-host-page.mjs') }],
  ['/csp-guard.mjs', { type: 'text/javascript; charset=utf-8', file: path.join(sdkRoot, 'acceptance', 'csp-guard.mjs') }],
  ['/agentx-frame.html', { type: 'text/html; charset=utf-8', file: path.join(sdkRoot, 'agentx-frame.html') }],
  ['/agentx-frame.css', { type: 'text/css; charset=utf-8', file: path.join(sdkRoot, 'agentx-frame.css') }],
  ['/agentx-frame-main.mjs', { type: 'text/javascript; charset=utf-8', file: path.join(sdkRoot, 'agentx-frame-main.mjs') }],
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
    const headers = {
      'Content-Type': asset.type,
      'Cache-Control': 'no-store',
      'X-Content-Type-Options': 'nosniff',
      'Referrer-Policy': 'no-referrer',
    };
    if (strictCspActive) headers['Content-Security-Policy'] = strictCsp;
    response.writeHead(200, headers);
    response.end(content);
  } catch {
    response.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
    response.end('static asset read failed');
  }
});
await new Promise((resolve, reject) => {
  staticServer.once('error', reject);
  // A containerized Firefox reaches the static origin through host.docker.internal,
  // so the harness must accept connections on the host interface in that mode.
  staticServer.listen(browserPort, containerMode ? '0.0.0.0' : '127.0.0.1', resolve);
});

const origin = `http://${containerMode ? 'host.docker.internal' : '127.0.0.1'}:${browserPort}`;
const fragment = new URLSearchParams({
  baseUrl: browserBaseUrl,
  token: issued.token,
  message,
  expectedReply,
}).toString();

const RESULT_EXPRESSION = "(() => { const el = document.getElementById('acceptance-result');"
  + " return el ? { status: el.dataset.status, text: el.textContent,"
  + " a11yReady: window.__agentxA11yReady === true } : null; })()";

async function cleanupProfile(profile) {
  for (let attempt = 0; attempt < 10; attempt++) {
    try {
      await rm(profile, { recursive: true, force: true });
      return;
    } catch {
      await sleep(200);
    }
  }
}

async function runChromiumScenario(pageUrl) {
  const profile = await mkdtemp(path.join(os.tmpdir(), 'agentx-browser-acceptance-'));
  let browser = null;
  let cdpSocket = null;
  let nextCommandId = 1;
  const pendingCommands = new Map();
  const cdp = (method, params = {}) => {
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
  };
  const deadline = Date.now() + timeoutMs;
  try {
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
    let debuggingPort = null;
    while (Date.now() < deadline) {
      if (browser.exitCode !== null) {
        throw new Error(`browser process exited before the debugging port appeared (code ${browser.exitCode})`);
      }
      try {
        const text = await readFile(path.join(profile, 'DevToolsActivePort'), 'utf8');
        const candidate = Number(text.split(/\r?\n/)[0]);
        if (Number.isInteger(candidate) && candidate > 0) {
          debuggingPort = candidate;
          break;
        }
      } catch {
        // The throwaway browser is still starting.
      }
      await sleep(100);
    }
    if (!debuggingPort) throw new Error('browser debugging port did not appear');

    let target = null;
    while (Date.now() < deadline) {
      if (browser.exitCode !== null) {
        throw new Error(`browser process exited before a page target appeared (code ${browser.exitCode})`);
      }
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
      let decoded;
      try {
        decoded = JSON.parse(String(event.data));
      } catch {
        return;
      }
      if (!decoded.id || !pendingCommands.has(decoded.id)) return;
      const pending = pendingCommands.get(decoded.id);
      pendingCommands.delete(decoded.id);
      if (decoded.error) pending.reject(new Error('browser debugging command failed'));
      else pending.resolve(decoded.result);
    });

    let a11yChecked = false;
    while (Date.now() < deadline) {
      if (browser.exitCode !== null) {
        throw new Error(`browser process exited before the acceptance result appeared (code ${browser.exitCode})`);
      }
      const evaluated = await cdp('Runtime.evaluate', {
        expression: RESULT_EXPRESSION, returnByValue: true,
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
          expression: `window.__agentxAxTreeVerified = ${ok ? 'true' : 'false'};`
            + ` window.__agentxA11yContinue && window.__agentxA11yContinue(${ok ? 'true' : 'false'})`,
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
    await cleanupProfile(profile);
  }
}

async function getFreePort() {
  const server = net.createServer();
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });
  const { port } = server.address();
  await new Promise((resolve) => server.close(resolve));
  return port;
}

// The docker CLI only forwards environment variables named with `-e` into the
// container, but do not even hand acceptance secrets to the CLI process.
function dockerEnvironment() {
  const env = { ...process.env };
  for (const key of Object.keys(env)) {
    if (key.startsWith('AGENTX_')) delete env[key];
  }
  return env;
}

async function connectMarionette(port, deadline, browser) {
  while (Date.now() < deadline) {
    if (browser && browser.exitCode !== null) {
      throw new Error(`Firefox exited before the Marionette port opened (code ${browser.exitCode})`);
    }
    const socket = await new Promise((resolve) => {
      const candidate = net.connect({ host: '127.0.0.1', port });
      const fail = () => {
        candidate.destroy();
        resolve(null);
      };
      candidate.once('connect', () => {
        candidate.removeListener('error', fail);
        resolve(candidate);
      });
      candidate.once('error', fail);
    });
    if (socket) return socket;
    await sleep(100);
  }
  throw new Error('Firefox Marionette port did not open');
}

async function withTimeout(promise, ms, label) {
  let timer;
  try {
    return await Promise.race([
      promise,
      new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error(label)), ms);
      }),
    ]);
  } finally {
    clearTimeout(timer);
  }
}

async function runFirefoxScenario(pageUrl) {
  const profile = await mkdtemp(path.join(os.tmpdir(), 'agentx-browser-firefox-'));
  let browser = null;
  let socket = null;
  let marionette = null;
  const containerName = `agentx-firefox-${randomUUID().slice(0, 12)}`;
  const deadline = Date.now() + timeoutMs;
  try {
    // In container mode Firefox listens on a fixed loopback port inside the
    // container and socat relays the published port to it (see the Dockerfile).
    const marionettePort = containerMode ? 2829 : await getFreePort();
    const prefs = [
      `user_pref("marionette.port", ${marionettePort});`,
      'user_pref("browser.shell.checkDefaultBrowser", false);',
      'user_pref("browser.startup.homepage_override.mstone", "ignore");',
      'user_pref("datareporting.policy.dataSubmissionEnabled", false);',
      'user_pref("app.update.enabled", false);',
      'user_pref("network.proxy.type", 0);',
      '',
    ].join('\n');
    await writeFile(path.join(profile, 'user.js'), prefs, 'utf8');
    let marionetteHostPort = marionettePort;
    if (containerMode) {
      marionetteHostPort = await getFreePort();
      const args = [
        'run',
        '--rm',
        '--name', containerName,
        ...(browserRunId ? ['--label', `agentx.browser.run=${browserRunId}`] : []),
        // Resolves to the host from the container on Docker Desktop and on
        // Linux engines (host-gateway), where the name is not defined by default.
        '--add-host=host.docker.internal:host-gateway',
        '--shm-size=256m',
        '-e', 'HOME=/tmp',
        '-e', 'MOZ_DISABLE_CONTENT_SANDBOX=1',
        '-e', 'MOZ_DISABLE_GMP_SANDBOX=1',
        '-v', `${profile}:/profile`,
        '-p', `127.0.0.1:${marionetteHostPort}:2828`,
        browserImage,
        '-headless',
        '-marionette',
        '-no-remote',
        '-profile', '/profile',
        'about:blank',
      ];
      browser = spawn('docker', args, {
        windowsHide: true,
        stdio: 'ignore',
        env: dockerEnvironment(),
      });
    } else {
      const args = [
        '-headless',
        '-marionette',
        '-no-remote',
        '-profile', profile,
        ...(process.platform === 'win32' ? ['-foreground'] : []),
        'about:blank',
      ];
      browser = spawn(browserPath, args, { windowsHide: true, stdio: 'ignore' });
    }
    browser.on('error', () => {});
    // The socat relay in the container accepts a TCP connection before Firefox
    // itself listens on its loopback Marionette port, then closes the relayed
    // connection. Retry the connection and handshake until Firefox answers.
    let handshakeFailure = null;
    while (Date.now() < deadline) {
      if (browser.exitCode !== null) {
        throw new Error(`Firefox exited before the Marionette handshake (code ${browser.exitCode})`);
      }
      let candidateSocket = null;
      try {
        candidateSocket = await connectMarionette(marionetteHostPort, deadline, browser);
        const candidate = createMarionetteClient(candidateSocket);
        await withTimeout(
          candidate.handshake,
          Math.max(1, Math.min(deadline - Date.now(), 5000)),
          'Firefox Marionette handshake timed out',
        );
        socket = candidateSocket;
        marionette = candidate;
        break;
      } catch (error) {
        handshakeFailure = error;
        if (candidateSocket) {
          try { candidateSocket.destroy(); } catch { /* ignore */ }
        }
        if (Date.now() < deadline) await sleep(200);
      }
    }
    if (!marionette) {
      throw handshakeFailure || new Error('Firefox Marionette handshake did not complete');
    }
    const send = (name, parameters) => withTimeout(
      marionette.send(name, parameters),
      Math.max(1, deadline - Date.now()),
      `Firefox Marionette ${name} timed out`,
    );
    await send('WebDriver:NewSession', {});
    await send('WebDriver:Navigate', { url: pageUrl });

    const execute = async (script) => unwrapWebDriverValue(
      await send('WebDriver:ExecuteScript', { script, args: [] }));

    let a11yChecked = false;
    while (Date.now() < deadline) {
      if (browser.exitCode !== null) {
        throw new Error(`Firefox exited before the acceptance result appeared (code ${browser.exitCode})`);
      }
      const value = await execute(
        "const el = document.getElementById('acceptance-result');"
        + ' return el ? { status: el.dataset.status, text: el.textContent,'
        + ' a11yReady: window.__agentxA11yReady === true } : null;');
      if (value && value.a11yReady && !a11yChecked) {
        a11yChecked = true;
        // Marionette has no CDP accessibility tree. The page has already
        // asserted the DOM roles/labels; mark the AX-tree step as DOM-only.
        await execute('window.__agentxAxTreeVerified = false;'
          + ' window.__agentxA11yContinue && window.__agentxA11yContinue(true);'
          + ' return true;');
        continue;
      }
      if (value && (value.status === 'passed' || value.status === 'failed')) {
        return value;
      }
      await sleep(250);
    }
    throw new Error('headless Firefox acceptance timed out');
  } finally {
    if (marionette) {
      try {
        await Promise.race([marionette.send('WebDriver:DeleteSession', {}), sleep(1500)]);
      } catch {
        // Fall through to process cleanup.
      }
    }
    if (socket) {
      try { socket.destroy(); } catch { /* ignore */ }
    }
    if (containerMode) {
      // Killing the docker CLI does not stop the container reliably; remove it
      // explicitly so a failed or timed-out run cannot leave Firefox running.
      await removeFirefoxContainer(containerName);
      if (browser && browser.exitCode === null) {
        await Promise.race([
          new Promise((resolve) => browser.once('close', resolve)),
          sleep(2000),
        ]);
        if (browser.exitCode === null) browser.kill();
      }
    } else if (browser && browser.exitCode === null) {
      await Promise.race([
        new Promise((resolve) => browser.once('close', resolve)),
        sleep(2500),
      ]);
      if (browser.exitCode === null) browser.kill();
    }
    await cleanupProfile(profile);
  }
}

async function removeFirefoxContainer(name) {
  try {
    const child = spawn('docker', ['rm', '-f', name], {
      windowsHide: true,
      stdio: 'ignore',
      env: dockerEnvironment(),
    });
    child.on('error', () => {});
    await Promise.race([
      new Promise((resolve) => child.once('close', resolve)),
      sleep(5000),
    ]);
    if (child.exitCode === null) child.kill();
  } catch {
    // Container cleanup is best-effort; the container name is unique per run.
  }
}

let exitCode = 0;
try {
  for (const scenario of scenarios) {
    strictCspActive = scenario === 'strict-csp';
    const pageUrl = `${origin}/browser-host.html?scenario=${encodeURIComponent(scenario)}#${fragment}`;
    const result = browserKind === 'firefox'
      ? await runFirefoxScenario(pageUrl)
      : await runChromiumScenario(pageUrl);
    const text = String(result?.text || '');
    if (text.includes(issued.token) || text.includes(adminKey)) {
      throw new Error('browser result contained a sensitive value');
    }
    if (result?.status !== 'passed' || !text.includes('BROWSER SDK ACCEPTANCE PASSED')) {
      if (text) console.error(text.split('\n')[0]);
      throw new Error(`${browserKind} headless browser acceptance failed for scenario ${scenario}`);
    }
    if (!text.includes(`scenario=${scenario}`)) {
      throw new Error(`browser result did not report scenario ${scenario}`);
    }
    if (!text.includes('cspViolations=0')) {
      throw new Error(`scenario ${scenario} did not report zero CSP violations`);
    }
    if (!text.includes('iframeSandbox=allow-scripts allow-same-origin allow-forms')) {
      throw new Error(`scenario ${scenario} did not report the iframe sandbox`);
    }
    if (scenario === 'strict-csp' && !text.includes('cspHeaderStrict=true')) {
      throw new Error('strict CSP scenario did not verify the response header');
    }
    console.log(text.trim());
    console.log(`scenario=${scenario}`);
    console.log(`cspMode=${scenario === 'strict-csp' ? 'strict-response-header' : 'baseline'}`);
    if (browserKind === 'firefox') {
      console.log('axTreeSemanticsNote=Firefox run uses DOM ARIA assertions; CDP AX tree is Chromium-only');
    }
  }
  console.log(`browser=${process.platform === 'win32' ? 'headless-windows' : 'headless'}`);
  console.log(`browserName=${process.env.AGENTX_BROWSER_NAME || 'unknown'}`);
  console.log(`browserKind=${browserKind}`);
  if (containerMode) {
    console.log('browserContainer=docker');
    console.log(`browserImage=${browserImage}`);
  }
  console.log(`scenarios=${scenarios.join(',')}`);
  console.log(`BROWSER SDK ACCEPTANCE SCENARIOS PASSED: ${scenarios.join(', ')}`);
} catch (error) {
  exitCode = 1;
  console.error(error?.message || 'headless browser acceptance failed');
} finally {
  await new Promise((resolve) => staticServer.close(resolve));
}
if (exitCode !== 0) process.exit(exitCode);
