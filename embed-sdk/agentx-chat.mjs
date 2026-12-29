/**
 * Optional zero-dependency Web Component built on AgentXEmbedClient.
 *
 * Importing this module in a browser registers <agentx-chat>. It is a
 * minimal chat surface (shadow DOM, text-only model output, cancel button and
 * approval event forwarding), not a full application or a replacement for
 * the host's own consent/approval UI.
 */

import { AgentXEmbedClient } from './agentx-embed.mjs';

export const AGENTX_CHAT_TAG = 'agentx-chat';
const BaseElement = typeof globalThis.HTMLElement !== 'undefined'
  ? globalThis.HTMLElement
  : class {};

/**
 * Shadow DOM styles. They are applied through a Constructable Stylesheet so
 * strict CSP hosts do not need `style-src 'unsafe-inline'`; a `<style>`
 * element is only a fallback for browsers without `replaceSync`.
 */
export const AGENTX_CHAT_STYLES = `
  :host {
    --agentx-chat-bg: #fff;
    --agentx-chat-panel: #f8fafc;
    --agentx-chat-border: #d1d5db;
    --agentx-chat-border-soft: #e5e7eb;
    --agentx-chat-text: #1f2937;
    --agentx-chat-muted: #6b7280;
    --agentx-chat-input-bg: #fff;
    --agentx-chat-button-bg: #fff;
    --agentx-chat-button-text: #1f2937;
    --agentx-chat-button-border: #cbd5e1;
    --agentx-chat-user-bg: #2563eb;
    --agentx-chat-user-text: #fff;
    --agentx-chat-assistant-bg: #f3f4f6;
    --agentx-chat-assistant-text: #111827;
    --agentx-chat-error-bg: #fef2f2;
    --agentx-chat-error-border: #fecaca;
    --agentx-chat-error-text: #991b1b;
    --agentx-chat-shadow: 0 2px 12px rgba(0,0,0,.06);
    color-scheme: light;
    display: block;
    font-family: system-ui, -apple-system, "Segoe UI", sans-serif;
    color: var(--agentx-chat-text);
  }
  :host([theme="dark"]) {
    --agentx-chat-bg: #111827;
    --agentx-chat-panel: #1f2937;
    --agentx-chat-border: #4b5563;
    --agentx-chat-border-soft: #374151;
    --agentx-chat-text: #f9fafb;
    --agentx-chat-muted: #9ca3af;
    --agentx-chat-input-bg: #111827;
    --agentx-chat-button-bg: #1f2937;
    --agentx-chat-button-text: #f9fafb;
    --agentx-chat-button-border: #4b5563;
    --agentx-chat-user-bg: #2563eb;
    --agentx-chat-user-text: #fff;
    --agentx-chat-assistant-bg: #1f2937;
    --agentx-chat-assistant-text: #f9fafb;
    --agentx-chat-error-bg: #450a0a;
    --agentx-chat-error-border: #7f1d1d;
    --agentx-chat-error-text: #fecaca;
    --agentx-chat-shadow: none;
    color-scheme: dark;
  }
  @media (prefers-color-scheme: dark) {
    :host([theme="auto"]) {
      --agentx-chat-bg: #111827;
      --agentx-chat-panel: #1f2937;
      --agentx-chat-border: #4b5563;
      --agentx-chat-border-soft: #374151;
      --agentx-chat-text: #f9fafb;
      --agentx-chat-muted: #9ca3af;
      --agentx-chat-input-bg: #111827;
      --agentx-chat-button-bg: #1f2937;
      --agentx-chat-button-text: #f9fafb;
      --agentx-chat-button-border: #4b5563;
      --agentx-chat-user-bg: #2563eb;
      --agentx-chat-user-text: #fff;
      --agentx-chat-assistant-bg: #1f2937;
      --agentx-chat-assistant-text: #f9fafb;
      --agentx-chat-error-bg: #450a0a;
      --agentx-chat-error-border: #7f1d1d;
      --agentx-chat-error-text: #fecaca;
      --agentx-chat-shadow: none;
      color-scheme: dark;
    }
  }
  .chat { border: 1px solid var(--agentx-chat-border); border-radius: 14px; overflow: hidden; background: var(--agentx-chat-bg); box-shadow: var(--agentx-chat-shadow); }
  header { display: flex; align-items: center; justify-content: space-between; padding: 10px 14px; background: var(--agentx-chat-panel); border-bottom: 1px solid var(--agentx-chat-border-soft); }
  .title { font-weight: 650; font-size: 15px; }
  button { border: 1px solid var(--agentx-chat-button-border); border-radius: 8px; background: var(--agentx-chat-button-bg); color: var(--agentx-chat-button-text); padding: 6px 10px; cursor: pointer; font: inherit; }
  button:disabled { opacity: .5; cursor: default; }
  .messages { display: flex; flex-direction: column; gap: 8px; padding: 12px; min-height: 110px; max-height: 420px; overflow: auto; }
  .bubble { max-width: 88%; padding: 8px 11px; border-radius: 12px; white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.45; }
  .bubble.user { align-self: flex-end; background: var(--agentx-chat-user-bg); color: var(--agentx-chat-user-text); }
  .bubble.assistant { align-self: flex-start; background: var(--agentx-chat-assistant-bg); color: var(--agentx-chat-assistant-text); }
  .bubble.assistant:empty::before { content: "…"; color: var(--agentx-chat-muted); }
  .bubble.error { align-self: flex-start; background: var(--agentx-chat-error-bg); color: var(--agentx-chat-error-text); border: 1px solid var(--agentx-chat-error-border); }
  form { display: flex; gap: 8px; align-items: flex-end; padding: 8px; border-top: 1px solid var(--agentx-chat-border-soft); }
  textarea { flex: 1; min-height: 42px; max-height: 140px; resize: vertical; border: 1px solid var(--agentx-chat-button-border); border-radius: 9px; padding: 8px; font: inherit; background: var(--agentx-chat-input-bg); color: var(--agentx-chat-text); }
  .actions { display: flex; gap: 6px; }
  .status { min-height: 20px; padding: 0 12px 8px; color: var(--agentx-chat-muted); font-size: 12px; }
  button:focus-visible, textarea:focus-visible { outline: 3px solid #2563eb; outline-offset: 2px; }
`;

function applyChatStyles(shadowRoot) {
  const documentRef = shadowRoot.ownerDocument;
  const view = documentRef?.defaultView;
  const Sheet = view?.CSSStyleSheet;
  if (typeof Sheet === 'function' && typeof Sheet.prototype?.replaceSync === 'function') {
    try {
      const sheet = new Sheet();
      sheet.replaceSync(AGENTX_CHAT_STYLES);
      const existing = Array.isArray(shadowRoot.adoptedStyleSheets)
        ? shadowRoot.adoptedStyleSheets
        : [];
      shadowRoot.adoptedStyleSheets = [...existing, sheet];
      return true;
    } catch {
      // Fall through to the legacy style element only when constructable
      // stylesheets are unavailable or rejected by the runtime.
    }
  }
  if (!documentRef) return false;
  const style = documentRef.createElement('style');
  style.textContent = AGENTX_CHAT_STYLES;
  shadowRoot.prepend(style);
  return false;
}

const TEMPLATE = `
<section class="chat" part="root" role="region" aria-labelledby="agentx-chat-title" aria-busy="false">
  <header part="header">
    <span class="title" id="agentx-chat-title" part="title"></span>
    <button class="new" type="button" part="new-session">New</button>
  </header>
  <div class="messages" part="messages" role="log" aria-live="polite" aria-relevant="additions text"></div>
  <form part="form">
    <textarea part="input" rows="2" aria-label="Message" aria-keyshortcuts="Escape"></textarea>
    <div class="actions" role="group" aria-label="Message actions">
      <button class="cancel" type="button" part="cancel" hidden>Stop</button>
      <button class="send" type="submit" part="send">Send</button>
    </div>
  </form>
  <div class="status" part="status" role="status" aria-live="polite"></div>
</section>`;

export class AgentXChatElement extends BaseElement {
  static get observedAttributes() {
    return ['base-url', 'token', 'title', 'placeholder', 'theme', 'session-id'];
  }

  constructor() {
    super();
    this.attachShadow({ mode: 'open' });
    this.shadowRoot.innerHTML = TEMPLATE;
    this._hasConstructableStyles = applyChatStyles(this.shadowRoot);
    this._client = null;
    this._sessionId = null;
    this._runId = null;
    this._abort = null;
    this._sending = false;
    this._title = this.shadowRoot.querySelector('.title');
    this._chat = this.shadowRoot.querySelector('.chat');
    this._messages = this.shadowRoot.querySelector('.messages');
    this._form = this.shadowRoot.querySelector('form');
    this._textarea = this.shadowRoot.querySelector('textarea');
    this._send = this.shadowRoot.querySelector('.send');
    this._cancel = this.shadowRoot.querySelector('.cancel');
    this._status = this.shadowRoot.querySelector('.status');
    this._form.addEventListener('submit', (event) => {
      event.preventDefault();
      void this.sendMessage();
    });
    this._chat.addEventListener('keydown', (event) => {
      // Never act on Enter/Escape while an IME composition is active; some
      // browsers report the Enter that commits a composition as keyCode 229.
      if (event.isComposing || event.keyCode === 229) return;
      if (event.key === 'Escape' && this._sending) {
        event.preventDefault();
        void this.cancel();
        return;
      }
      if (event.target === this._textarea && event.key === 'Enter' && !event.shiftKey) {
        event.preventDefault();
        void this.sendMessage();
      }
    });
    this._cancel.addEventListener('click', () => {
      void this.cancel();
    });
    this.shadowRoot.querySelector('.new').addEventListener('click', () => {
      this.newSession();
      this._focusComposer();
    });
    this._refreshLabels();
  }

  connectedCallback() {
    this._refreshLabels();
  }

  disconnectedCallback() {
    this._abort?.abort();
  }

  attributeChangedCallback(name, oldValue, newValue) {
    if (oldValue === newValue) return;
    this._refreshLabels();
    if (name === 'base-url' || name === 'token') {
      this._client = null;
      this._abort?.abort();
    }
    if (name === 'session-id' && !this._sending) {
      const configured = (newValue || '').trim();
      this._sessionId = configured || null;
      this._runId = null;
      this._messages.replaceChildren();
      this._statusText('');
    }
  }

  _refreshLabels() {
    const title = this.getAttribute('title') || 'AgentX';
    const placeholder = this.getAttribute('placeholder') || 'Ask AgentX…';
    if (this._title) this._title.textContent = title;
    if (this._textarea) this._textarea.placeholder = placeholder;
  }

  _ensureClient() {
    if (!this._client) {
      this._client = new AgentXEmbedClient({
        baseUrl: this.getAttribute('base-url'),
        token: this.getAttribute('token'),
      });
    }
    return this._client;
  }

  _setBusy(busy) {
    this._send.disabled = busy;
    this._cancel.hidden = !busy;
    this._cancel.disabled = !busy || !this._runId;
    this._textarea.setAttribute('aria-busy', busy ? 'true' : 'false');
    this._chat.setAttribute('aria-busy', busy ? 'true' : 'false');
  }

  _statusText(text) {
    this._status.textContent = text;
  }

  _isFocusWithin() {
    return Boolean(this.shadowRoot.activeElement)
      || this.ownerDocument?.activeElement === this;
  }

  _focusComposer() {
    try {
      this._textarea.focus({ preventScroll: true });
    } catch {
      this._textarea.focus();
    }
  }

  _restoreComposerFocus() {
    const active = this.shadowRoot.activeElement;
    if (active === this._textarea) return;
    const documentRef = this.ownerDocument;
    const hostFocused = documentRef?.activeElement === this;
    // Disabling the focused Send button makes real browsers drop focus to
    // <body>. Only treat that as focus loss when no other control was chosen.
    const lostToBody = documentRef?.activeElement === documentRef?.body
      || documentRef?.activeElement === null;
    if (active === this._send || active === this._cancel
        || (hostFocused && !active) || (!active && lostToBody)) {
      this._focusComposer();
    }
  }

  _append(role, text) {
    const bubble = this.shadowRoot.ownerDocument.createElement('div');
    bubble.className = `bubble ${role}`;
    if (role === 'error') bubble.setAttribute('role', 'alert');
    bubble.textContent = text;
    this._messages.append(bubble);
    this._messages.scrollTop = this._messages.scrollHeight;
    return bubble;
  }

  _renderCitations(citations) {
    const doc = this.shadowRoot.ownerDocument;
    const list = doc.createElement('div');
    list.className = 'bubble assistant citations';
    list.setAttribute('data-agentx-citations', '');
    if (!Array.isArray(citations) || citations.length === 0) {
      return;
    }
    const title = doc.createElement('div');
    title.textContent = 'Sources';
    list.append(title);
    for (const citation of citations) {
      const item = doc.createElement('div');
      item.className = 'citation';
      item.textContent = [
        citation?.documentName,
        citation?.headingPath,
        citation?.locator,
        citation?.excerpt,
      ].filter((value) => typeof value === 'string' && value.length > 0)
        .join(' · ');
      if (item.textContent) list.append(item);
    }
    this._messages.append(list);
    this._messages.scrollTop = this._messages.scrollHeight;
  }

  _dispatch(name, detail) {
    this.dispatchEvent(new CustomEvent(name, {
      detail,
      bubbles: true,
      composed: true,
    }));
  }

  get sessionId() {
    return this._sessionId
      || (this.getAttribute('session-id') || '').trim()
      || null;
  }

  get runId() {
    return this._runId;
  }

  get isSending() {
    return this._sending;
  }

  newSession() {
    this._abort?.abort();
    this._sessionId = null;
    this._runId = null;
    if (this.hasAttribute('session-id')) this.removeAttribute('session-id');
    this._messages.replaceChildren();
    this._statusText('');
  }

  async cancel() {
    if (!this._client || !this._runId || !this._sending) return null;
    try {
      const cancelled = await this._client.cancelRun(this._runId);
      this._statusText('Cancelling…');
      return cancelled;
    } catch (error) {
      this._dispatchError(error);
      return null;
    }
  }

  /**
   * Renames the currently owned session. The returned promise rejects when
   * there is no active session or the server rejects the title/ownership.
   */
  async renameSession(title) {
    const sessionId = this._sessionId
      || (this.getAttribute('session-id') || '').trim();
    if (!sessionId) {
      throw new Error('No active session');
    }
    const session = await this._ensureClient().renameSession(sessionId, title);
    this._sessionId = session?.sessionId || sessionId;
    return session;
  }

  /**
   * Sends one message. When called from the form it uses the textarea;
   * programmatic callers may pass the text explicitly.
   */
  async sendMessage(text, options = {}) {
    const { idempotencyKey } = options ?? {};
    const message = (text ?? this._textarea.value).trim();
    if (!message || this._sending) return null;
    const focusWasInside = this._isFocusWithin();
    const client = this._ensureClient();
    this._runId = null;
    this._textarea.value = '';
    this._sending = true;
    this._setBusy(true);
    this._append('user', message);
    const assistant = this._append('assistant', '');
    this._statusText('Connecting…');
    const controller = new AbortController();
    this._abort = controller;
    let finalResult = null;
    try {
      if (!this._sessionId) {
        const configured = (this.getAttribute('session-id') || '').trim();
        if (configured) {
          this._sessionId = configured;
        } else {
          const session = await client.createSession({
            title: this.getAttribute('session-title') || 'AgentX chat',
            signal: controller.signal,
          });
          this._sessionId = session.sessionId;
        }
      }
      const started = await client.startRun(this._sessionId, message, {
        idempotencyKey,
        signal: controller.signal,
      });
      this._runId = started.runId;
      this._cancel.disabled = false;
      this._dispatch('agentx-run-started', {
        runId: started.runId,
        sessionId: this._sessionId,
      });
      let terminal = null;
      for await (const event of client.streamRun(started.runId, {
        after: 0,
        signal: controller.signal,
      })) {
        if (controller.signal.aborted) break;
        this._dispatch('agentx-event', event);
        if (event.type === 'message.delta' && typeof event.text === 'string') {
          assistant.textContent += event.text;
          this._messages.scrollTop = this._messages.scrollHeight;
        } else if (event.type === 'approval.requested') {
          this._statusText('Approval required');
          this._dispatch('agentx-approval-requested', event.data ?? {});
        }
        if (event.type === 'run.completed' || event.type === 'run.failed'
            || event.type === 'run.cancelled') {
          terminal = event;
          break;
        }
      }
      if (terminal?.type === 'run.completed') {
        const finalRun = await client.waitForRun(started.runId, {
          intervalMs: 50,
          timeoutMs: 10_000,
          signal: controller.signal,
        });
        if (typeof finalRun.reply === 'string') assistant.textContent = finalRun.reply;
        this._renderCitations(finalRun.citations);
        this._messages.scrollTop = this._messages.scrollHeight;
        this._statusText('Done');
        finalResult = finalRun;
        this._dispatch('agentx-run-complete', finalRun);
      } else if (terminal) {
        const message = terminal.type === 'run.failed'
          ? (terminal.error || 'Run failed')
          : 'Run cancelled';
        this._statusText(message);
        this._append('error', message);
        this._dispatch('agentx-run-terminal', terminal);
      } else {
        throw new Error('SSE stream ended without a terminal event');
      }
    } catch (error) {
      if (error?.name === 'AbortError' || controller.signal.aborted) {
        this._statusText('Stopped');
      } else {
        this._statusText(error?.message || 'AgentX request failed');
        this._append('error', error?.message || 'AgentX request failed');
        this._dispatchError(error);
      }
    } finally {
      if (this._abort === controller) {
        this._abort = null;
        controller.abort();
      }
      this._sending = false;
      this._setBusy(false);
      if (focusWasInside) this._restoreComposerFocus();
    }
    return finalResult;
  }

  _dispatchError(error) {
    this._dispatch('agentx-error', {
      message: error?.message || 'AgentX request failed',
      status: error?.status ?? 0,
      code: error?.code ?? null,
    });
  }
}

/**
 * Registers the custom element on the supplied window/global (browser by
 * default). Returns false when already registered.
 */
export function registerAgentXChat(target = globalThis) {
  if (!target?.customElements || !target?.HTMLElement) {
    throw new TypeError('customElements and HTMLElement are required');
  }
  if (target.customElements.get(AGENTX_CHAT_TAG)) return false;
  target.customElements.define(AGENTX_CHAT_TAG, AgentXChatElement);
  return true;
}

if (typeof globalThis.customElements !== 'undefined'
  && typeof globalThis.HTMLElement !== 'undefined') {
  registerAgentXChat();
}
