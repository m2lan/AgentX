import {
  AgentXFrameConfigError,
  parseFrameConfig,
} from './agentx-frame-config.mjs';

/**
 * Default iframe sandbox for the AgentX frame page. The page needs scripts
 * to run, its own origin to call the AgentX API, and form controls; it does
 * not need top navigation, popups, plugins, or modals.
 */
export const AGENTX_FRAME_SANDBOX = 'allow-scripts allow-same-origin allow-forms';

/**
 * Configures an iframe for the AgentX frame page and applies validated
 * `agentx-frame:resize` messages to its CSS height. Returns a cleanup function
 * that removes the message listener.
 *
 * @param {HTMLIFrameElement} iframe
 * @param {{
 *   baseUrl: string,
 *   token: string,
 *   title?: string,
 *   sessionId?: string,
 *   theme?: 'light'|'dark'|'auto',
 *   frameUrl?: string,
 *   frameOrigin?: string,
 *   maxHeight?: number,
 *   sandbox?: string|null
 * }} options
 * @returns {() => void}
 */
export function attachAgentXFrame(iframe, options = {}) {
  if (!iframe || typeof iframe.setAttribute !== 'function') {
    throw new TypeError('attachAgentXFrame requires an iframe element');
  }
  const view = iframe.ownerDocument?.defaultView
    ?? (typeof window === 'undefined' ? null : window);
  if (!view) {
    throw new TypeError('attachAgentXFrame requires a window');
  }
  const {
    baseUrl, token, title, sessionId, theme,
    frameUrl = 'agentx-frame.html',
    frameOrigin,
    maxHeight = 100000,
    sandbox = AGENTX_FRAME_SANDBOX,
  } = options;
  if (!Number.isInteger(maxHeight) || maxHeight <= 0) {
    throw new AgentXFrameConfigError('maxHeight must be a positive integer');
  }
  if (sandbox !== null && typeof sandbox !== 'string') {
    throw new AgentXFrameConfigError('sandbox must be a string or null');
  }
  const params = new URLSearchParams({ 'base-url': baseUrl ?? '', token: token ?? '' });
  if (title) params.set('title', title);
  if (sessionId) params.set('session-id', sessionId);
  if (theme) params.set('theme', theme);
  const config = parseFrameConfig('#' + params.toString());
  const validated = new URLSearchParams({
    'base-url': config.baseUrl,
    token: config.token,
  });
  if (title) validated.set('title', title);
  if (config.sessionId) validated.set('session-id', config.sessionId);
  if (config.theme) validated.set('theme', config.theme);
  const expectedOrigin = frameOrigin ?? view.location.origin;
  if (frameOrigin) {
    let parsedOrigin;
    try {
      parsedOrigin = new URL(frameOrigin);
    } catch {
      throw new AgentXFrameConfigError('frameOrigin must be an http(s) origin');
    }
    if ((parsedOrigin.protocol !== 'http:' && parsedOrigin.protocol !== 'https:')
        || parsedOrigin.origin !== frameOrigin) {
      throw new AgentXFrameConfigError('frameOrigin must be an http(s) origin');
    }
  }

  const onMessage = (event) => {
    if (event.source !== iframe.contentWindow) return;
    if (event.origin !== expectedOrigin) return;
    if (event.data?.type !== 'agentx-frame:resize') return;
    if (!Number.isInteger(event.data.height) || event.data.height <= 0) return;
    iframe.style.height = `${Math.min(event.data.height, maxHeight)}px`;
  };
  view.addEventListener('message', onMessage);
  if (sandbox !== null) iframe.setAttribute('sandbox', sandbox);
  iframe.setAttribute('src', `${frameUrl}#${validated.toString()}`);
  return () => view.removeEventListener('message', onMessage);
}

export { AgentXFrameConfigError };
