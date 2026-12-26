import {
  AgentXFrameConfigError,
  parseFrameConfig,
} from './agentx-frame-config.mjs';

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
 *   maxHeight?: number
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
  } = options;
  if (!Number.isInteger(maxHeight) || maxHeight <= 0) {
    throw new AgentXFrameConfigError('maxHeight must be a positive integer');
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
  iframe.setAttribute('src', `${frameUrl}#${validated.toString()}`);
  return () => view.removeEventListener('message', onMessage);
}

export { AgentXFrameConfigError };
