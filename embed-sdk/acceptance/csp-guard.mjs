/**
 * Test-only Content-Security-Policy violation recorder. The acceptance page
 * includes it as its first module so every later violation is observable.
 * Only directive metadata is retained: blocked URIs, source samples and
 * script tokens must never be reported.
 */
const violations = Array.isArray(globalThis.__agentxCspViolations)
  ? globalThis.__agentxCspViolations
  : [];
globalThis.__agentxCspViolations = violations;
if (!globalThis.__agentxCspGuardReady) {
  globalThis.__agentxCspGuardReady = true;
  document.addEventListener('securitypolicyviolation', (event) => {
    violations.push({
      directive: String(event.effectiveDirective || event.violatedDirective || 'unknown'),
      disposition: String(event.disposition || 'enforce'),
    });
  });
}
