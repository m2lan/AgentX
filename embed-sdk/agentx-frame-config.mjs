/**
 * Parses an iframe target URL fragment for the static agentx-frame.html page.
 *
 * The fragment is intentionally used instead of the query string: tokens in
 * a fragment are not sent to the server serving the host page and do not
 * appear in Referer headers. The HTML page must still use only a short-lived
 * embed token and must not print or persist it.
 */

export class AgentXFrameConfigError extends Error {
  constructor(message) {
    super(message);
    this.name = 'AgentXFrameConfigError';
  }
}

/**
 * @param {string} hash location.hash (with or without leading '#')
 * @returns {{baseUrl: string, token: string, sessionId?: string, theme?: 'light'|'dark'|'auto'}}
 */
export function parseFrameConfig(hash) {
  const raw = typeof hash === 'string' ? hash : '';
  const params = new URLSearchParams(raw.startsWith('#') ? raw.slice(1) : raw);
  const baseUrl = (params.get('base-url') || '').trim();
  const token = (params.get('token') || '').trim();
  if (!baseUrl) {
    throw new AgentXFrameConfigError('base-url is required in the iframe URL fragment');
  }
  let parsed;
  try {
    parsed = new URL(baseUrl);
  } catch {
    throw new AgentXFrameConfigError('base-url must be an absolute http(s) URL');
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new AgentXFrameConfigError('base-url must be an absolute http(s) URL');
  }
  const authority = parsed.href.slice(parsed.protocol.length + 2).split('/', 1)[0];
  if (parsed.username || authority.includes('@')) {
    throw new AgentXFrameConfigError('base-url must not include credentials');
  }
  if (parsed.search || parsed.hash) {
    throw new AgentXFrameConfigError('base-url must not include a query or fragment');
  }
  if (!token) {
    throw new AgentXFrameConfigError('token is required in the iframe URL fragment');
  }
  if (token.includes('\r') || token.includes('\n')) {
    throw new AgentXFrameConfigError('token must not contain line breaks');
  }
  if (token.length > 8192) {
    throw new AgentXFrameConfigError('token is too long');
  }
  const sessionId = (params.get('session-id') || '').trim();
  if (sessionId.length > 160) {
    throw new AgentXFrameConfigError('session-id is too long');
  }
  const theme = (params.get('theme') || '').trim();
  if (theme && !['light', 'dark', 'auto'].includes(theme)) {
    throw new AgentXFrameConfigError('theme must be light, dark, or auto');
  }
  const config = {
    baseUrl: parsed.toString().replace(/\/+$/, ''),
    token,
  };
  if (sessionId) config.sessionId = sessionId;
  if (theme) config.theme = theme;
  return config;
}
