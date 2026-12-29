import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { AgentView } from '../src/api/types';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRouter: () => ({ push }),
}));

const api = vi.hoisted(() => ({
  issueDebugToken: vi.fn(),
}));
vi.mock('../src/api/console', () => api);

import DebugPanel from '../src/components/DebugPanel.vue';

const publishedAgent: AgentView = {
  agentId: 'agent-a',
  draft: {
    name: 'Support',
    description: 'd',
    systemPrompt: 'Prompt v1',
    modelRef: 'default',
    tools: [],
    revision: 1,
    updatedAt: '2026-12-28T08:00:00Z',
    updatedBy: 'admin',
  },
  published: {
    version: 1,
    sourceRevision: 1,
    name: 'Support',
    description: 'd',
    systemPrompt: 'Prompt v1',
    modelRef: 'default',
    tools: [],
    publishedAt: '2026-12-28T08:00:00Z',
    publishedBy: 'admin',
  },
  latestVersion: 1,
  publishedVersion: 1,
  unpublishedChanges: false,
  createdAt: '2026-12-28T08:00:00Z',
  createdBy: 'admin',
};

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('DebugPanel', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('aborts an active SSE stream when unmounted', async () => {
    api.issueDebugToken.mockResolvedValue({
      token: 'debug-token-1',
      expiresAt: new Date(Date.now() + 900_000).toISOString(),
      externalUserId: 'console-debug:admin',
    });

    let streamSignal: AbortSignal | undefined;
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes('/v1/runs?')) {
        return jsonResponse([]);
      }
      if (url.endsWith('/v1/sessions') && init?.method === 'POST') {
        return jsonResponse({ sessionId: 'sess-1', title: 'debug', createdAt: '2026-12-28T08:00:00Z', updatedAt: '2026-12-28T08:00:00Z' });
      }
      if (url.endsWith('/v1/sessions/sess-1/runs') && init?.method === 'POST') {
        return jsonResponse({
          runId: 'run-1',
          sessionId: 'sess-1',
          status: 'running',
          reply: null,
          error: null,
          agentVersion: 1,
          createdAt: '2026-12-28T08:00:00Z',
          completedAt: null,
        }, 202);
      }
      if (url.includes('/v1/runs/run-1/events/stream')) {
        streamSignal = init?.signal ?? undefined;
        const stream = new ReadableStream<Uint8Array>({
          start(controller) {
            init?.signal?.addEventListener('abort', () => {
              controller.error(new DOMException('Aborted', 'AbortError'));
            }, { once: true });
          },
        });
        return new Response(stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        });
      }
      throw new Error(`unexpected request ${init?.method} ${url}`);
    });
    vi.stubGlobal('fetch', fetchMock);

    const wrapper = mount(DebugPanel, {
      props: { agent: publishedAgent, csrfToken: 'csrf-1' },
    });
    await flushPromises();

    await wrapper.find('[data-testid="debug-message"]').setValue('hello stream');
    await wrapper.find('[data-testid="debug-start"]').trigger('click');
    await flushPromises();

    expect(streamSignal).toBeDefined();
    expect(streamSignal?.aborted).toBe(false);

    wrapper.unmount();
    expect(streamSignal?.aborted).toBe(true);
  });

  it('re-issues the debug token on expiry and on a 401 response', async () => {
    api.issueDebugToken
      .mockResolvedValueOnce({
        token: 'token-1',
        expiresAt: new Date(Date.now() + 900_000).toISOString(),
        externalUserId: 'console-debug:admin',
      })
      .mockResolvedValueOnce({
        token: 'token-2',
        expiresAt: new Date(Date.now() - 1_000).toISOString(),
        externalUserId: 'console-debug:admin',
      })
      .mockResolvedValueOnce({
        token: 'token-3',
        expiresAt: new Date(Date.now() + 900_000).toISOString(),
        externalUserId: 'console-debug:admin',
      });

    let calls = 0;
    vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes('/v1/runs?')) {
        calls += 1;
        const auth = (init?.headers as Record<string, string>)?.Authorization;
        if (calls === 1) {
          expect(auth).toBe('Bearer token-1');
          return jsonResponse({ code: 'unauthenticated', message: 'Expired' }, 401);
        }
        if (calls === 2) {
          expect(auth).toBe('Bearer token-2');
          return jsonResponse([]);
        }
        expect(auth).toBe('Bearer token-3');
        return jsonResponse([]);
      }
      throw new Error(`unexpected request ${url}`);
    }));

    const wrapper = mount(DebugPanel, {
      props: { agent: publishedAgent, csrfToken: 'csrf-1' },
    });
    await flushPromises();
    expect(api.issueDebugToken).toHaveBeenCalledTimes(2);
    expect(wrapper.find('[data-testid="debug-error"]').exists()).toBe(false);

    await wrapper.find('[data-testid="debug-refresh"]').trigger('click');
    await flushPromises();
    expect(api.issueDebugToken).toHaveBeenCalledTimes(3);
  });
});
