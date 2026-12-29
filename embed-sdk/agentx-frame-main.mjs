import { parseFrameConfig } from './agentx-frame-config.mjs';
import './agentx-chat.mjs';

// Record CSP violations (metadata only) for the acceptance harness and for
// host-side diagnostics. This runs before the component is created so a
// strict host can prove that the iframe rendered with zero violations.
if (!Array.isArray(window.__agentxCspViolations)) {
  const violations = [];
  window.__agentxCspViolations = violations;
  document.addEventListener('securitypolicyviolation', (event) => {
    violations.push({
      directive: String(event.effectiveDirective || event.violatedDirective || 'unknown'),
      disposition: String(event.disposition || 'enforce'),
    });
  });
}

const mount = document.getElementById('mount');
const message = document.getElementById('message');
try {
  const hash = window.location.hash;
  const config = parseFrameConfig(hash);
  // The token came from the fragment; remove it from the visible URL and
  // history entry before rendering any content.
  window.history.replaceState(null, '', window.location.pathname + window.location.search);
  const chat = document.createElement('agentx-chat');
  chat.setAttribute('base-url', config.baseUrl);
  chat.setAttribute('token', config.token);
  chat.setAttribute('title',
    new URLSearchParams(hash.startsWith('#') ? hash.slice(1) : hash).get('title') || 'AgentX');
  if (config.sessionId) {
    chat.setAttribute('session-id', config.sessionId);
  }
  if (config.theme) {
    chat.setAttribute('theme', config.theme);
  }
  mount.append(chat);
  if (window.parent !== window) {
    let lastHeight = 0;
    const reportHeight = () => {
      const height = Math.ceil(Math.max(
        document.documentElement.scrollHeight,
        document.body.scrollHeight));
      if (height > 0 && height !== lastHeight) {
        lastHeight = height;
        window.parent.postMessage({ type: 'agentx-frame:resize', height }, '*');
      }
    };
    new ResizeObserver(reportHeight).observe(document.body);
    window.addEventListener('load', reportHeight, { once: true });
    reportHeight();
  }
} catch (error) {
  mount.hidden = true;
  message.hidden = false;
  message.textContent = error?.message || 'AgentX iframe configuration is invalid';
}
