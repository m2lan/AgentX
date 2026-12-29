import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: {} }),
  useRouter: () => ({ push }),
}));

import ApprovalsView from '../src/views/ApprovalsView.vue';
import { session } from '../src/stores/session';

const pendingApproval = {
  approvalId: 'apr-1',
  runId: 'run-1',
  toolCallId: 'call-1',
  toolName: 'synthetic_write_note',
  arguments: { note: 'synthetic approval' },
  status: 'pending',
  createdAt: '2026-12-28T08:00:00Z',
  decidedAt: null,
  decidedBy: null,
  completedAt: null,
  error: null,
  decisionReason: null,
  approvalsReceived: 0,
  requiredApprovals: 1,
};

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

function installFetch(handler: (url: string, init?: RequestInit) => Response) {
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    return handler(url, init);
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

describe('ApprovalsView', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    session.approver = {
      username: 'approver',
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      agentId: 'agent-a',
      externalUserId: 'approver-1',
      csrfToken: 'approver-csrf',
      expiresAt: '2026-12-29T00:00:00Z',
    };
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('lists pending approvals with arguments and vote counts, then approves with a reason', async () => {
    let queue: unknown[] = [pendingApproval];
    let approved = false;
    const fetchMock = installFetch((url, init) => {
      if (url === '/console/api/approvals/token' && init?.method === 'POST') {
        expect((init.headers as Record<string, string>)['X-AgentX-CSRF-Token'])
          .toBe('approver-csrf');
        return jsonResponse({
          token: 'embed-token',
          expiresAt: new Date(Date.now() + 900_000).toISOString(),
          externalUserId: 'approver-1',
        });
      }
      if (url.endsWith('/v1/approvals/pending?limit=50')) {
        return jsonResponse(queue);
      }
      if (url.endsWith('/v1/runs/run-1/approvals/apr-1/approve') && init?.method === 'POST') {
        approved = true;
        expect(init.body).toBe(JSON.stringify({ reason: 'looks good' }));
        queue = [];
        return jsonResponse({ ...pendingApproval, status: 'approved', approvalsReceived: 1, decidedBy: 'approver-1', decisionReason: 'looks good' });
      }
      throw new Error(`unexpected request ${init?.method} ${url}`);
    });

    const wrapper = mount(ApprovalsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    expect(fetchMock).toHaveBeenCalled();
    expect(wrapper.find('[data-testid="approval-item-apr-1"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="approval-votes-apr-1"]').text()).toContain('0/1');
    expect(wrapper.find('[data-testid="approval-arguments-apr-1"]').text())
      .toContain('synthetic approval');

    await wrapper.find('[data-testid="approval-reason-apr-1"]').setValue('looks good');
    await wrapper.find('[data-testid="approval-approve-apr-1"]').trigger('click');
    await flushPromises();
    expect(approved).toBe(true);
    expect(wrapper.find('[data-testid="approval-notice"]').text()).toContain('已批准');
    expect(wrapper.find('[data-testid="approvals-empty"]').exists()).toBe(true);
  });

  it('refreshes the queue and shows a safe error after a conflict', async () => {
    const fetchMock = installFetch((url, init) => {
      if (url === '/console/api/approvals/token') {
        return jsonResponse({
          token: 'embed-token',
          expiresAt: new Date(Date.now() + 900_000).toISOString(),
          externalUserId: 'approver-1',
        });
      }
      if (url.endsWith('/v1/approvals/pending?limit=50')) {
        return jsonResponse(fetchMock.mock.calls.length > 2 ? [] : [pendingApproval]);
      }
      if (url.endsWith('/v1/runs/run-1/approvals/apr-1/reject') && init?.method === 'POST') {
        return jsonResponse({ code: 'conflict', message: 'Approval already decided' }, 409);
      }
      throw new Error(`unexpected request ${url}`);
    });

    const wrapper = mount(ApprovalsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    await wrapper.find('[data-testid="approval-reject-apr-1"]').trigger('click');
    await flushPromises();
    expect(wrapper.find('[data-testid="approval-error"]').text()).toContain('Approval already decided');
    expect(wrapper.find('[data-testid="approvals-empty"]').exists()).toBe(true);
  });

  it('re-issues the approver token before calling the API when it is near expiry', async () => {
    let tokenCount = 0;
    installFetch((url, init) => {
      if (url === '/console/api/approvals/token') {
        tokenCount += 1;
        return jsonResponse({
          token: `embed-token-${tokenCount}`,
          expiresAt: tokenCount === 1
            ? new Date(Date.now() - 1_000).toISOString()
            : new Date(Date.now() + 900_000).toISOString(),
          externalUserId: 'approver-1',
        });
      }
      if (url.endsWith('/v1/approvals/pending?limit=50')) {
        const auth = (init?.headers as Record<string, string>)?.Authorization;
        expect(auth).toBe(`Bearer embed-token-${tokenCount}`);
        return jsonResponse([pendingApproval]);
      }
      throw new Error(`unexpected request ${url}`);
    });

    const wrapper = mount(ApprovalsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    expect(tokenCount).toBe(1);

    await wrapper.find('[data-testid="approvals-refresh"]').trigger('click');
    await flushPromises();
    expect(tokenCount).toBe(2);
    expect(wrapper.find('[data-testid="approval-item-apr-1"]').exists()).toBe(true);
  });

  it('re-issues the approver token and retries once after a 401 from the queue API', async () => {
    let tokenCount = 0;
    let queueCalls = 0;
    installFetch((url) => {
      if (url === '/console/api/approvals/token') {
        tokenCount += 1;
        return jsonResponse({
          token: `embed-token-${tokenCount}`,
          expiresAt: new Date(Date.now() + 900_000).toISOString(),
          externalUserId: 'approver-1',
        });
      }
      if (url.endsWith('/v1/approvals/pending?limit=50')) {
        queueCalls += 1;
        if (queueCalls === 1) {
          return jsonResponse({ code: 'unauthenticated', message: 'Expired token' }, 401);
        }
        return jsonResponse([pendingApproval]);
      }
      throw new Error(`unexpected request ${url}`);
    });

    const wrapper = mount(ApprovalsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    expect(tokenCount).toBe(2);
    expect(queueCalls).toBe(2);
    expect(wrapper.find('[data-testid="approval-item-apr-1"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="approval-error"]').exists()).toBe(false);
  });
});
