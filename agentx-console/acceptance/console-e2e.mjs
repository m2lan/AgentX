/**
 * Real headless-browser acceptance for the AgentX pilot console.
 *
 * Launched by scripts/verify-console-acceptance.ps1 against a real packaged
 * server (contract runtime, temporary SQLite, local HTTP/MCP connector
 * catalogs). Credentials and short-lived tokens are supplied through the
 * environment and never printed or written to browser storage.
 */
import { mkdtemp, rm, readFile, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { createHash, randomBytes } from 'node:crypto';

const baseUrl = (process.env.AGENTX_BASE_URL || '').replace(/\/+$/, '');
const adminUser = process.env.AGENTX_CONSOLE_ADMIN_USERNAME || '';
const adminPassword = process.env.AGENTX_CONSOLE_ADMIN_PASSWORD || '';
const approverUser = process.env.AGENTX_CONSOLE_APPROVER_USERNAME || '';
const approverPassword = process.env.AGENTX_CONSOLE_APPROVER_PASSWORD || '';
const tenant = process.env.AGENTX_CONSOLE_TENANT || '';
const workspace = process.env.AGENTX_CONSOLE_WORKSPACE || '';
const agentId = process.env.AGENTX_AGENT_ID || 'agent-e2e';
const browserPath = process.env.AGENTX_BROWSER_PATH || '';
const timeoutMs = Number(process.env.AGENTX_BROWSER_TIMEOUT_MS || 120_000);
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const promptV1 = 'You are the console e2e agent.';
const promptV2 = 'You are the console e2e agent v2.';

if (!baseUrl || !adminUser || !adminPassword || !approverUser || !approverPassword
  || !tenant || !workspace) {
  throw new Error('console acceptance environment is incomplete');
}
if (!browserPath) throw new Error('AGENTX_BROWSER_PATH is required');

function digest(value) {
  return createHash('sha256').update(value, 'utf8').digest('hex').slice(0, 16);
}

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

class Cdp {
  constructor(socket) {
    this.socket = socket;
    this.nextId = 1;
    this.pending = new Map();
    socket.addEventListener('message', (event) => {
      let message;
      try { message = JSON.parse(String(event.data)); } catch { return; }
      if (!message.id || !this.pending.has(message.id)) return;
      const pending = this.pending.get(message.id);
      this.pending.delete(message.id);
      if (message.error) pending.reject(new Error('browser debugging command failed'));
      else pending.resolve(message.result);
    });
  }

  static async connect(wsUrl) {
    const socket = new WebSocket(wsUrl);
    await new Promise((resolve, reject) => {
      socket.addEventListener('open', resolve, { once: true });
      socket.addEventListener('error', () => reject(new Error('browser socket failed')), { once: true });
    });
    return new Cdp(socket);
  }

  send(method, params = {}) {
    if (!this.socket || this.socket.readyState !== 1) {
      return Promise.reject(new Error('browser socket is not open'));
    }
    return new Promise((resolve, reject) => {
      const id = this.nextId++;
      this.pending.set(id, { resolve, reject });
      try {
        this.socket.send(JSON.stringify({ id, method, params }));
      } catch {
        this.pending.delete(id);
        reject(new Error('browser debugging send failed'));
      }
    });
  }

  close() {
    try { this.socket.close(); } catch { /* ignore */ }
  }
}

class BrowserPage {
  constructor(cdp) {
    this.cdp = cdp;
  }

  async evaluate(expression) {
    const result = await this.cdp.send('Runtime.evaluate', {
      expression,
      returnByValue: true,
      awaitPromise: true,
    });
    if (result?.exceptionDetails) {
      throw new Error('page script failed');
    }
    return result?.result?.value;
  }

  async waitFor(expression, label, timeout = 20_000) {
    const deadline = Date.now() + timeout;
    while (Date.now() < deadline) {
      try {
        const value = await this.evaluate(`Boolean(${expression})`);
        if (value) return;
      } catch {
        // The page may be navigating/reloading.
      }
      await sleep(100);
    }
    throw new Error(`timed out waiting for ${label}`);
  }

  async waitForSelector(selector, timeout = 20_000) {
    await this.waitFor(`document.querySelector(${JSON.stringify(selector)})`, `selector ${selector}`, timeout);
  }

  async text(selector) {
    return this.evaluate(`(() => { const el = document.querySelector(${JSON.stringify(selector)}); return el ? el.textContent : null; })()`);
  }

  async click(selector) {
    const clicked = await this.evaluate(`(() => {
      const el = document.querySelector(${JSON.stringify(selector)});
      if (!el) return false;
      el.click();
      return true;
    })()`);
    assert(clicked, `missing clickable element ${selector}`);
  }

  async setValue(selector, value) {
    const updated = await this.evaluate(`(() => {
      const el = document.querySelector(${JSON.stringify(selector)});
      if (!el) return false;
      const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype
        : el instanceof HTMLSelectElement ? HTMLSelectElement.prototype
        : HTMLInputElement.prototype;
      const setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
      setter.call(el, ${JSON.stringify(value)});
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      return true;
    })()`);
    assert(updated, `missing input element ${selector}`);
  }

  async uploadFile(selector, filePath) {
    const documentNode = await this.cdp.send('DOM.getDocument', { depth: 0 });
    const found = await this.cdp.send('DOM.querySelector', {
      nodeId: documentNode.root.nodeId,
      selector,
    });
    assert(found?.nodeId, `missing file input ${selector}`);
    await this.cdp.send('DOM.setFileInputFiles', {
      nodeId: found.nodeId,
      files: [filePath],
    });
  }

  async clickCheckbox(selector) {
    const result = await this.evaluate(`(() => {
      const el = document.querySelector(${JSON.stringify(selector)});
      if (!el) return 'missing';
      if (el.disabled) return 'disabled';
      if (!el.checked) el.click();
      return el.checked ? 'checked' : 'unchecked';
    })()`);
    assert(result === 'checked', `checkbox ${selector} was not enabled/checked (${result})`);
  }

  async waitEnabled(selector, timeout = 20_000) {
    await this.waitFor(`(() => {
      const el = document.querySelector(${JSON.stringify(selector)});
      return el && !el.disabled;
    })()`, `enabled ${selector}`, timeout);
  }

  async navigateHash(hash, label) {
    await this.evaluate(`location.hash = ${JSON.stringify(hash)}`);
    if (label) await this.waitForSelector(label);
  }

  async cookies() {
    const result = await this.cdp.send('Network.getAllCookies');
    return Array.isArray(result?.cookies) ? result.cookies : [];
  }

  async reload() {
    await this.cdp.send('Page.reload', { ignoreCache: true });
    await sleep(200);
  }
}

async function waitForDebuggingPort(profile, deadline) {
  const file = path.join(profile, 'DevToolsActivePort');
  while (Date.now() < deadline) {
    try {
      const text = await readFile(file, 'utf8');
      const port = Number(text.split(/\r?\n/)[0]);
      if (Number.isInteger(port) && port > 0) return port;
    } catch {
      // still starting
    }
    await sleep(100);
  }
  throw new Error('browser debugging port did not appear');
}

async function findTarget(debuggingPort, deadline) {
  while (Date.now() < deadline) {
    try {
      const response = await fetch(`http://127.0.0.1:${debuggingPort}/json/list`);
      if (response.ok) {
        const targets = await response.json();
        const target = targets.find((item) => item.type === 'page'
          && typeof item.webSocketDebuggerUrl === 'string');
        if (target) return target;
      }
    } catch {
      // still starting
    }
    await sleep(100);
  }
  throw new Error('browser page target did not appear');
}

async function createSecondPage(debuggingPort, url) {
  const response = await fetch(
    `http://127.0.0.1:${debuggingPort}/json/new?${encodeURIComponent(url)}`,
    { method: 'PUT' },
  );
  if (!response.ok) throw new Error('could not open second browser window');
  const target = await response.json();
  const cdp = await Cdp.connect(target.webSocketDebuggerUrl);
  return new BrowserPage(cdp);
}

async function adminApiLogin() {
  const response = await fetch(`${baseUrl}/console/api/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: adminUser, password: adminPassword }),
  });
  if (!response.ok) throw new Error('admin API login failed');
  const cookies = response.headers.getSetCookie?.()
    ?? [response.headers.get('set-cookie') || ''];
  const cookie = cookies.map((value) => value.split(';', 2)[0]).filter(Boolean).join('; ');
  const body = await response.json();
  return { cookie, csrfToken: body.csrfToken };
}

async function seedApproval(session) {
  const response = await fetch(`${baseUrl}/console/api/acceptance/approvals`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Cookie: session.cookie,
      'X-AgentX-CSRF-Token': session.csrfToken,
    },
    body: JSON.stringify({ agentId }),
  });
  if (!response.ok) throw new Error(`approval seed failed (HTTP ${response.status})`);
  return response.json();
}

async function seedExecution(session) {
  const response = await fetch(`${baseUrl}/console/api/acceptance/executions`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Cookie: session.cookie,
      'X-AgentX-CSRF-Token': session.csrfToken,
    },
    body: JSON.stringify({ agentId }),
  });
  if (!response.ok) throw new Error(`execution seed failed (HTTP ${response.status})`);
  return response.json();
}

async function assertNoBrowserStorage(page, label) {
  const storage = await page.evaluate(`({
    local: Object.keys(localStorage),
    session: Object.keys(sessionStorage),
    body: document.documentElement.outerHTML,
  })`);
  assert(storage.local.length === 0 && storage.session.length === 0, `${label}: browser storage is not empty`);
  assert(!storage.body.includes(adminPassword) && !storage.body.includes(approverPassword),
    `${label}: password text appeared in the page`);
  assert(!storage.body.includes('X-AgentX-Admin-Key'), `${label}: admin key header name appeared in the page`);
}

async function assertCookie(page, name, label) {
  const cookies = await page.cookies();
  const cookie = cookies.find((item) => item.name === name);
  assert(cookie, `${label}: ${name} cookie missing`);
  assert(cookie.httpOnly === true, `${label}: ${name} not HttpOnly`);
  assert(String(cookie.sameSite || '').toLowerCase() === 'strict', `${label}: ${name} SameSite not Strict`);
}

let browser = null;
let mainCdp = null;
let secondPage = null;
let profile = null;
const passed = [];

try {
  profile = await mkdtemp(path.join(os.tmpdir(), 'agentx-console-e2e-'));
  browser = spawn(browserPath, [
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
    `${baseUrl}/console/#/login`,
  ], { windowsHide: true, stdio: 'ignore' });
  browser.on('error', () => {});
  const deadline = Date.now() + timeoutMs;
  const debuggingPort = await waitForDebuggingPort(profile, deadline);
  const target = await findTarget(debuggingPort, deadline);
  mainCdp = await Cdp.connect(target.webSocketDebuggerUrl);
  const page = new BrowserPage(mainCdp);
  await mainCdp.send('Page.enable');
  await mainCdp.send('Network.enable');

  // 1. Login + workbench summary.
  await page.waitForSelector('[data-testid="login-page"]');
  await page.setValue('[data-testid="login-username"]', adminUser);
  await page.setValue('[data-testid="login-password"]', adminPassword);
  await page.click('[data-testid="login-submit"]');
  await page.waitForSelector('[data-testid="workbench"]');
  await page.waitFor(`document.querySelector('[data-testid="db-health"]')?.textContent.includes('可达')`, 'database health');
  const workbenchText = await page.evaluate('document.body.innerText');
  assert(workbenchText.includes('HTTP 连接器') && workbenchText.includes('MCP 连接器'), 'workbench connector summary missing');
  await assertCookie(page, 'AGENTX_CONSOLE_SESSION', 'admin login');
  await assertNoBrowserStorage(page, 'after admin login');
  passed.push('login-workbench');

  // 2. Empty list then create draft.
  await page.navigateHash('#/agents', '[data-testid="agents-page"]');
  await page.waitForSelector('[data-testid="agents-empty"]');
  await page.click('[data-testid="toggle-create"]');
  await page.waitForSelector('[data-testid="create-agent-form"]');
  await page.setValue('[data-testid="create-agent-id"]', agentId);
  await page.setValue('[data-testid="create-agent-name"]', 'Console E2E');
  await page.setValue('[data-testid="create-agent-description"]', 'synthetic browser acceptance');
  await page.setValue('[data-testid="create-agent-prompt"]', promptV1);
  await page.click('[data-testid="create-agent-submit"]');
  await page.waitForSelector('[data-testid="agent-detail"]');
  await page.waitFor(`location.hash.includes(${JSON.stringify(agentId)})`, 'agent detail route');
  await page.waitForSelector('[data-testid="not-published-badge"]');
  await page.waitForSelector('[data-testid="tool-list"]');
  passed.push('empty-list-create');

  // 3. Console catalog: bind only read-only tools; write tools are disabled.
  const writeDisabled = await page.evaluate(`(() => {
    const el = document.querySelector('[data-testid="tool-checkbox-sdk_write_note"]');
    return el ? el.disabled : null;
  })()`);
  assert(writeDisabled === true, 'MCP write tool should be visible but not bindable');
  await page.clickCheckbox('[data-testid="tool-checkbox-orders_read"]');
  await page.clickCheckbox('[data-testid="tool-checkbox-sdk_echo"]');
  await page.setValue('[data-testid="agent-prompt"]', promptV1);
  await page.click('[data-testid="save-draft"]');
  await page.waitFor(`document.querySelector('[data-testid="draft-revision"]')?.textContent.includes('2')`, 'draft revision 2');
  await page.waitForSelector('[data-testid="save-draft"][disabled]');

  // 4. Publish v1 with confirmation.
  await page.waitForSelector('[data-testid="publish-button"]:not([disabled])');
  await page.click('[data-testid="publish-button"]');
  await page.waitForSelector('[data-testid="publish-confirm-box"]');
  await page.click('[data-testid="confirm-publish"]');
  await page.waitForSelector('[data-testid="published-badge"]');
  await page.waitFor(`document.querySelector('[data-testid="published-badge"]')?.textContent.includes('v1')`, 'published v1');
  const publishedPrompt = await page.text('[data-testid="published-prompt"]');
  assert(publishedPrompt === promptV1, 'published prompt mismatch');
  const publishedTools = await page.text('[data-testid="published-tools"]');
  assert(publishedTools.includes('orders_read') && publishedTools.includes('sdk_echo'), 'published tool binding missing');
  passed.push('catalog-bind-publish-v1');

  // 5. Open a second window before editing; it will hold revision 2.
  secondPage = await createSecondPage(
    debuggingPort, `${baseUrl}/console/#/agents/${encodeURIComponent(agentId)}`);
  await secondPage.waitForSelector('[data-testid="agent-detail"]');
  await secondPage.waitForSelector('[data-testid="published-badge"]');

  // 6. Debug run with prompt v1 and bound tools.
  await page.click('[data-testid="tab-debug"]');
  await page.waitForSelector('[data-testid="debug-start"]:not([disabled])');
  await page.setValue('[data-testid="debug-message"]', 'hello console e2e');
  await page.click('[data-testid="debug-start"]');
  await page.waitForSelector('[data-testid="debug-run-detail"]');
  await page.waitFor(`document.querySelector('[data-testid="debug-status"]')?.textContent.trim() === 'succeeded'`, 'debug v1 succeeded', 30_000);
  const replyV1 = await page.text('[data-testid="debug-reply"]');
  assert(replyV1.includes('contract version=1'), 'debug v1 reply did not use version 1');
  assert(replyV1.includes(`prompt=${digest(promptV1)}`), 'debug v1 prompt digest mismatch');
  assert(replyV1.includes('tools=orders_read,sdk_echo'), 'debug v1 tool set mismatch');
  const versionV1 = await page.text('[data-testid="debug-version"]');
  assert(versionV1.includes('v1'), 'debug v1 version badge mismatch');
  passed.push('debug-v1-prompt-tools');

  // 7. Publish v2 and verify the other window gets a revision conflict.
  await page.click('[data-testid="tab-config"]');
  await page.waitForSelector('[data-testid="agent-prompt"]');
  await page.setValue('[data-testid="agent-prompt"]', promptV2);
  await page.waitForSelector('[data-testid="save-draft"]:not([disabled])');
  await page.click('[data-testid="save-draft"]');
  await page.waitFor(`document.querySelector('[data-testid="agent-notice"]')?.textContent.includes('修订 3')`, 'draft saved revision 3');
  await page.waitForSelector('[data-testid="publish-button"]:not([disabled])');
  await page.click('[data-testid="publish-button"]');
  await page.waitForSelector('[data-testid="publish-confirm-box"]');
  await page.click('[data-testid="confirm-publish"]');
  await page.waitFor(`document.querySelector('[data-testid="published-badge"]')?.textContent.includes('v2')`, 'published v2');
  await secondPage.waitForSelector('[data-testid="agent-prompt"]');
  await secondPage.setValue('[data-testid="agent-prompt"]', 'stale second window edit');
  await secondPage.waitForSelector('[data-testid="save-draft"]:not([disabled])');
  await secondPage.click('[data-testid="save-draft"]');
  await secondPage.waitForSelector('[data-testid="conflict-banner"]');
  const conflictText = await secondPage.text('[data-testid="conflict-banner"]');
  assert(conflictText.includes('其他窗口'), 'second window conflict banner missing');
  await secondPage.click('[data-testid="reload-conflict"]');
  await secondPage.waitFor(`document.querySelector('[data-testid="published-badge"]')?.textContent.includes('v2')`, 'second window reloaded');
  passed.push('two-window-conflict-and-reload');

  // 8. New debug run uses version 2; old run remains version 1.
  await page.click('[data-testid="tab-debug"]');
  await page.waitForSelector('[data-testid="debug-start"]:not([disabled])');
  await page.setValue('[data-testid="debug-message"]', 'second message');
  await page.click('[data-testid="debug-start"]');
  await page.waitFor(`document.querySelector('[data-testid="debug-version"]')?.textContent.includes('v2')
    && document.querySelector('[data-testid="debug-status"]')?.textContent.trim() === 'succeeded'`, 'debug v2 succeeded', 30_000);
  const replyV2 = await page.text('[data-testid="debug-reply"]');
  assert(replyV2.includes('contract version=2'), 'debug v2 reply did not use version 2');
  assert(replyV2.includes(`prompt=${digest(promptV2)}`), 'debug v2 prompt digest mismatch');
  assert(replyV2.includes('tools=orders_read,sdk_echo'), 'debug v2 tool set mismatch');
  const runsText = await page.text('[data-testid="debug-runs"]');
  assert(runsText.includes('v1') && runsText.includes('v2'), 'debug run history should show pinned v1 and v2');
  passed.push('debug-v2-pinned-history');

  // 9. Cancel a slow run, then reload and replay persisted events.
  await page.setValue('[data-testid="debug-message"]', 'slow:cancel');
  await page.click('[data-testid="debug-start"]');
  await page.waitForSelector('[data-testid="debug-streaming"]');
  await page.waitForSelector('[data-testid="debug-cancel"]:not([disabled])');
  await page.click('[data-testid="debug-cancel"]');
  await page.waitFor(`document.querySelector('[data-testid="debug-status"]')?.textContent.trim() === 'cancelled'`, 'cancelled run', 30_000);
  await page.waitFor(`document.querySelector('[data-testid="debug-events"]')?.textContent.includes('run.cancelled')`, 'cancelled events');
  passed.push('debug-cancel');

  await page.reload();
  await page.waitForSelector('[data-testid="agent-detail"]');
  await page.waitForSelector('[data-testid="agent-title"]');
  await page.click('[data-testid="tab-debug"]');
  await page.waitFor(`document.querySelectorAll('[data-testid="debug-runs"] tbody tr').length >= 3`, 'debug run history after reload', 30_000);
  const selectedCompleted = await page.evaluate(`(() => {
    const rows = [...document.querySelectorAll('[data-testid="debug-runs"] tbody tr')];
    const completed = rows.find((row) => row.textContent.includes('succeeded') && row.textContent.includes('v2'))
      || rows.find((row) => row.textContent.includes('succeeded'));
    if (!completed) return false;
    completed.querySelector('button')?.click();
    return true;
  })()`);
  assert(selectedCompleted, 'no completed debug run available for replay');
  await page.waitForSelector('[data-testid="debug-run-detail"]');
  await page.waitFor(`document.querySelectorAll('[data-testid="debug-events"] .event-row').length > 0`, 'replayed events');
  const replayText = await page.text('[data-testid="debug-events"]');
  assert(replayText.includes('run.completed'), 'persisted completed event missing after replay');
  passed.push('reload-replay-events');

  // 9b. Knowledge base upload, chunk governance, read-only search, Agent binding and citations.
  const knowledgeFile = path.join(profile, 'e2e-orders.md');
  await writeFile(
    knowledgeFile,
    '# Orders\n\n订单状态查询说明：可通过订单号查询待支付和已完成状态。\n',
    'utf8',
  );
  await page.navigateHash('#/knowledge-bases', '[data-testid="knowledge-bases-view"]');
  await page.waitForSelector('[data-testid="knowledge-empty"]');
  await page.click('[data-testid="knowledge-create-toggle"]');
  await page.setValue('[data-testid="knowledge-create-name"]', 'E2E Orders');
  await page.setValue(
    '[data-testid="knowledge-create-description"]',
    'Knowledge acceptance handbook',
  );
  await page.click('[data-testid="knowledge-create-submit"]');
  await page.waitForSelector('[data-testid^="knowledge-open-"]');
  await page.click('[data-testid^="knowledge-open-"]');
  await page.waitForSelector('[data-testid="knowledge-detail-view"]');
  const knowledgeBaseId = await page.evaluate(`location.hash.split('/').pop()`);
  await page.uploadFile('[data-testid="knowledge-upload-input"]', knowledgeFile);
  await page.waitFor(
    `document.querySelector('[data-testid^="knowledge-doc-status-"]')?.textContent.trim() === 'READY'`,
    'knowledge document READY',
    45_000,
  );

  await page.click('[data-testid="knowledge-search-tab"]');
  await page.setValue('[data-testid="knowledge-search-query"]', '订单状态查询');
  await page.click('[data-testid="knowledge-search-submit"]');
  await page.waitForSelector('[data-testid="knowledge-search-hit-0"]');

  await page.click('[data-testid="knowledge-documents-tab"]');
  const openChunks = await page.evaluate(`(() => {
    const button = [...document.querySelectorAll('button')]
      .find((item) => item.textContent.trim() === '分块');
    if (!button) return false;
    button.click();
    return true;
  })()`);
  assert(openChunks, 'knowledge chunk action missing');
  await page.waitForSelector('[data-testid^="knowledge-chunk-toggle-"]');
  const chunkToggle = await page.evaluate(
    `document.querySelector('[data-testid^="knowledge-chunk-toggle-"]')?.getAttribute('data-testid')`,
  );
  assert(chunkToggle, 'knowledge chunk toggle missing');
  await page.click(`[data-testid="${chunkToggle}"]`);
  await page.waitFor(
    `document.querySelector('[data-testid="knowledge-notice"]')?.textContent.includes('禁用')`,
    'knowledge chunk disabled',
  );

  await page.click('[data-testid="knowledge-search-tab"]');
  await page.click('[data-testid="knowledge-search-submit"]');
  await page.waitForSelector('[data-testid="knowledge-search-empty"]');

  await page.click('[data-testid="knowledge-chunks-tab"]');
  await page.click(`[data-testid="${chunkToggle}"]`);
  await page.waitFor(
    `document.querySelector('[data-testid="knowledge-notice"]')?.textContent.includes('启用')`,
    'knowledge chunk re-enabled',
  );
  await page.click('[data-testid="knowledge-search-tab"]');
  await page.click('[data-testid="knowledge-search-submit"]');
  await page.waitForSelector('[data-testid="knowledge-search-hit-0"]');

  await page.navigateHash(
    `#/agents/${encodeURIComponent(agentId)}`,
    '[data-testid="agent-detail"]',
  );
  await page.waitForSelector(`[data-testid="agent-knowledge-${knowledgeBaseId}"]`);
  await page.clickCheckbox(`[data-testid="agent-knowledge-${knowledgeBaseId}"]`);
  await page.waitForSelector('[data-testid="save-draft"]:not([disabled])');
  await page.click('[data-testid="save-draft"]');
  await page.waitFor(
    `document.querySelector('[data-testid="agent-notice"]')?.textContent.includes('修订 4')`,
    'knowledge binding draft saved',
  );
  await page.waitForSelector('[data-testid="publish-button"]:not([disabled])');
  await page.click('[data-testid="publish-button"]');
  await page.waitForSelector('[data-testid="publish-confirm-box"]');
  await page.click('[data-testid="confirm-publish"]');
  await page.waitFor(
    `document.querySelector('[data-testid="published-badge"]')?.textContent.includes('v3')`,
    'published v3 with knowledge binding',
  );

  await page.click('[data-testid="tab-debug"]');
  await page.waitForSelector('[data-testid="debug-start"]:not([disabled])');
  await page.setValue('[data-testid="debug-message"]', '订单状态查询');
  await page.click('[data-testid="debug-start"]');
  await page.waitFor(
    `document.querySelector('[data-testid="debug-version"]')?.textContent.includes('v3')
      && document.querySelector('[data-testid="debug-status"]')?.textContent.trim() === 'succeeded'`,
    'knowledge-backed debug run succeeded',
    30_000,
  );
  const knowledgeReply = await page.text('[data-testid="debug-reply"]');
  assert(knowledgeReply.includes('contract version=3'), 'knowledge run used the wrong version');
  assert(knowledgeReply.includes('knowledge_hits=1'), 'knowledge run did not retrieve the uploaded document');
  assert(knowledgeReply.includes('knowledge_search'), 'knowledge tool missing from runtime tool summary');
  await page.waitForSelector('[data-testid="debug-citation-0"]');
  const citationText = await page.text('[data-testid="debug-citations"]');
  assert(citationText.includes('e2e-orders.md'), 'citation document name missing');
  assert(citationText.includes('Orders'), 'citation heading path missing');
  assert(citationText.includes('line:'), 'citation locator missing');
  const knowledgeEvents = await page.text('[data-testid="debug-events"]');
  assert(knowledgeEvents.includes('retrieval.completed'), 'retrieval.completed event missing');
  passed.push('knowledge-upload-govern-search-agent-citations');

  // 10. Platform admin is not an approver. Seed a genuine pending approval.
  const adminSession = await adminApiLogin();
  await page.navigateHash('#/approvals');
  await page.waitForSelector('[data-testid="approver-login-page"]');
  assert((await page.evaluate('location.hash')).includes('/approvals/login'), 'admin should not enter approvals directly');
  assert((await page.evaluate(`document.cookie`)) === '', 'session cookie must not be readable by script');

  const firstApproval = await seedApproval(adminSession);
  await page.setValue('[data-testid="approver-username"]', approverUser);
  await page.setValue('[data-testid="approver-password"]', approverPassword);
  await page.click('[data-testid="approver-login-submit"]');
  await page.waitForSelector('[data-testid="approvals-page"]');
  await page.waitForSelector(`[data-testid="approval-item-${firstApproval.approvalId}"]`);
  const approvalArguments = await page.text(`[data-testid="approval-arguments-${firstApproval.approvalId}"]`);
  assert(approvalArguments.includes('synthetic console approval acceptance'), 'approval arguments missing');
  const approvalVotes = await page.text(`[data-testid="approval-votes-${firstApproval.approvalId}"]`);
  assert(approvalVotes.includes('0/1'), 'approval vote count should start at 0/1');
  await assertCookie(page, 'AGENTX_CONSOLE_APPROVER_SESSION', 'approver login');
  assert((await page.cookies()).some((item) => item.name === 'AGENTX_CONSOLE_SESSION'),
    'admin cookie should still be separate from approver cookie');

  await page.setValue(`[data-testid="approval-reason-${firstApproval.approvalId}"]`, 'rejected by e2e');
  await page.click(`[data-testid="approval-reject-${firstApproval.approvalId}"]`);
  await page.waitFor(`document.querySelector('[data-testid="approval-notice"]')?.textContent.includes('已拒绝')`, 'approval rejected');
  await page.waitForSelector('[data-testid="approvals-empty"]');
  passed.push('approver-separate-identity-reject');

  const secondApproval = await seedApproval(adminSession);
  await page.click('[data-testid="approvals-refresh"]');
  await page.waitForSelector(`[data-testid="approval-item-${secondApproval.approvalId}"]`);
  await page.setValue(`[data-testid="approval-reason-${secondApproval.approvalId}"]`, 'approved by e2e');
  await page.click(`[data-testid="approval-approve-${secondApproval.approvalId}"]`);
  await page.waitFor(`document.querySelector('[data-testid="approval-notice"]')?.textContent.includes('已批准')`, 'approval approved');
  await page.waitForSelector('[data-testid="approvals-empty"]');
  passed.push('approval-approve-with-reason');

  // 10a. Synthetic UNKNOWN_OUTCOME execution is visible and reconciled in the console.
  const execution = await seedExecution(adminSession);
  await page.click('[data-testid="tab-executions"]');
  await page.waitForSelector(`[data-testid="execution-item-${execution.executionId}"]`);
  const ledgerText = await page.text(`[data-testid="execution-item-${execution.executionId}"]`);
  assert(ledgerText.includes('timeout') && ledgerText.includes(execution.executionId),
    'execution ledger row missing failure class or id');
  await page.click(`[data-testid="execution-resolve-${execution.executionId}"]`);
  await page.waitForSelector('[data-testid="execution-resolve-dialog"]');
  await page.setValue('[data-testid="execution-resolve-outcome"]', 'failed');
  await page.setValue('[data-testid="execution-resolve-note"]',
    'e2e checked upstream: no business record was written');
  await page.click('[data-testid="execution-resolve-submit"]');
  await page.waitFor(
    `document.querySelector('[data-testid="execution-notice"]')?.textContent.includes('已记录核销结论')`,
    'execution resolution notice',
  );
  await page.waitForSelector(`[data-testid="execution-resolution-${execution.executionId}"]`);
  const resolutionText = await page.text(`[data-testid="execution-resolution-${execution.executionId}"]`);
  assert(resolutionText.includes('no business record was written'),
    'execution resolution note missing');
  passed.push('execution-ledger-resolve');

  // 10b. Read-only admin operation log contains management actions and no sensitive text.
  await page.navigateHash('#/audit', '[data-testid="operation-log-page"]');
  await page.waitFor(
    `document.querySelector('[data-testid="audit-list"]')?.textContent.includes('agent.publish')`,
    'admin audit agent.publish',
  );
  const auditText = await page.text('[data-testid="audit-list"]');
  assert(auditText.includes('platform_admin') || auditText.includes('workspace_admin'),
    'admin audit role metadata missing');
  assert(auditText.includes('agent.create') && auditText.includes('login'),
    'admin audit action metadata missing');
  assert(!auditText.includes(promptV1) && !auditText.includes(adminPassword),
    'sensitive text leaked into admin audit view');
  passed.push('admin-audit-log');

  // 11. Admin logout; replaying navigation in the same browser is rejected.
  await page.navigateHash('#/');
  await page.waitForSelector('[data-testid="workbench"]');
  await page.click('[data-testid="logout-admin"]');
  await page.waitForSelector('[data-testid="login-page"]');
  await page.navigateHash('#/agents');
  await page.waitForSelector('[data-testid="login-page"]');
  await assertNoBrowserStorage(page, 'after logout');
  passed.push('logout-replay-blocked');

  const result = await page.evaluate(`document.body.innerText`);
  assert(!String(result).includes(adminPassword) && !String(result).includes(approverPassword),
    'password text appeared in final page');
  console.log(`CONSOLE ACCEPTANCE PASSED: ${passed.join(', ')}`);
  console.log(`consoleAgent=${agentId} tenant=${tenant} workspace=${workspace}`);
} finally {
  try { secondPage?.cdp?.close(); } catch { /* ignore */ }
  if (mainCdp) {
    try { await Promise.race([mainCdp.send('Browser.close'), sleep(1000)]); } catch { /* ignore */ }
    mainCdp.close();
  }
  if (browser && browser.exitCode === null) {
    await Promise.race([
      new Promise((resolve) => browser.once('close', resolve)),
      sleep(2000),
    ]);
    if (browser.exitCode === null) browser.kill();
  }
  if (profile) {
    for (let attempt = 0; attempt < 5; attempt++) {
      try {
        await rm(profile, { recursive: true, force: true });
        break;
      } catch {
        await sleep(200);
      }
    }
  }
}
