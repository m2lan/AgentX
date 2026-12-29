/**
 * Builds the strict Content-Security-Policy used by the acceptance harness.
 * It intentionally contains no 'unsafe-inline', 'unsafe-eval' or wildcard
 * source; the only cross-origin connection allowed is the AgentX API origin
 * the page was configured with.
 */
export function buildStrictCsp(apiOrigin) {
  let parsed;
  try {
    parsed = new URL(apiOrigin);
  } catch {
    throw new TypeError('apiOrigin must be an absolute http(s) origin');
  }
  if ((parsed.protocol !== 'http:' && parsed.protocol !== 'https:')
      || parsed.origin !== apiOrigin) {
    throw new TypeError('apiOrigin must be an absolute http(s) origin');
  }
  return [
    "default-src 'self'",
    "script-src 'self'",
    "style-src 'self'",
    "img-src 'self' data:",
    "font-src 'self'",
    `connect-src 'self' ${parsed.origin}`,
    "frame-src 'self'",
    "object-src 'none'",
    "base-uri 'none'",
    "form-action 'self'",
    "frame-ancestors 'self'",
  ].join('; ');
}
