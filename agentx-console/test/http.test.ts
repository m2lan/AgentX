import { afterEach, describe, expect, it, vi } from 'vitest';
import { ConsoleApiError, request } from '../src/api/http';

describe('console http client', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('sends same-origin credentials and CSRF only for writes', async () => {
    const fetchMock = vi.fn(async (_input: RequestInfo | URL, init?: RequestInit) => {
      return new Response(JSON.stringify({ ok: true }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    await request('GET', '/console/api/agents');
    const getInit = fetchMock.mock.calls[0][1] as RequestInit;
    expect(getInit.credentials).toBe('same-origin');
    expect((getInit.headers as Record<string, string>)['X-AgentX-CSRF-Token']).toBeUndefined();
    expect(JSON.stringify(getInit.headers)).not.toMatch(/Admin-Key/i);

    await request('POST', '/console/api/agents', { agentId: 'a' }, { csrfToken: 'csrf-1' });
    const postInit = fetchMock.mock.calls[1][1] as RequestInit;
    expect((postInit.headers as Record<string, string>)['X-AgentX-CSRF-Token']).toBe('csrf-1');
    expect(postInit.body).toBe('{"agentId":"a"}');
    expect(JSON.stringify(postInit.headers)).not.toMatch(/Admin-Key/i);
  });

  it('maps a non-2xx response to a safe ConsoleApiError', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(
      JSON.stringify({ code: 'conflict', message: 'Agent draft has been modified' }),
      { status: 409, headers: { 'Content-Type': 'application/json' } },
    )));

    const error = (await request('PUT', '/console/api/agents/a/draft', {}, { csrfToken: 'x' })
      .catch((caught) => caught)) as ConsoleApiError;
    expect(error).toBeInstanceOf(ConsoleApiError);
    expect(error.status).toBe(409);
    expect(error.code).toBe('conflict');
    expect(error.message).toContain('modified');
  });

  it('maps network failures to a generic retryable error without leaking details', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('socket secret detail'); }));

    const error = (await request('GET', '/console/api/agents')
      .catch((caught) => caught)) as ConsoleApiError;
    expect(error).toBeInstanceOf(ConsoleApiError);
    expect(error.status).toBe(0);
    expect(error.code).toBe('network_error');
    expect(error.message).not.toContain('secret detail');
  });
});
