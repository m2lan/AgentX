import { flushPromises, mount } from '@vue/test-utils';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: {} }),
  useRouter: () => ({ push }),
}));

import ApprovalsView from '../src/views/ApprovalsView.vue';
import { session } from '../src/stores/session';
import type { WriteExecution } from '../src/api/types';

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

const unknownExecution = {
  executionId: 'wxe-1',
  approvalId: 'apr-1',
  runId: 'run-1',
  toolCallId: 'call-1',
  toolName: 'synthetic_write_note',
  status: 'unknown_outcome',
  idempotencyKey: 'apr-1',
  receiptDigest: null,
  failureClass: 'timeout',
  attemptCount: 1,
  createdAt: '2026-12-29T08:00:00Z',
  updatedAt: '2026-12-29T08:00:05Z',
  finishedAt: '2026-12-29T08:00:05Z',
  resolvedBy: null,
  resolvedAt: null,
  resolutionNote: null,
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

  it('filters the execution ledger and resolves an unknown outcome without re-executing', async () => {
    let current: WriteExecution = { ...unknownExecution, status: 'unknown_outcome' };
    const fetchMock = installFetch((url, init) => {
      if (url === '/console/api/approvals/token') {
        return jsonResponse({
          token: 'embed-token',
          expiresAt: new Date(Date.now() + 900_000).toISOString(),
          externalUserId: 'approver-1',
        });
      }
      if (url.endsWith('/v1/approvals/pending?limit=50')) {
        return jsonResponse([]);
      }
      if (url.startsWith('/console/api/approvals/executions?')) {
        return jsonResponse({ items: [current], nextCursor: null });
      }
      if (url === '/console/api/approvals/executions/wxe-1/resolve' && init?.method === 'POST') {
        expect((init.headers as Record<string, string>)['X-AgentX-CSRF-Token'])
          .toBe('approver-csrf');
        expect(JSON.parse(String(init.body))).toEqual({
          outcome: 'succeeded',
          note: 'checked upstream order',
        });
        current = {
          ...current,
          status: 'resolved_succeeded',
          resolvedBy: 'approver-1',
          resolvedAt: '2026-12-29T08:05:00Z',
          resolutionNote: 'checked upstream order',
        };
        return jsonResponse(current);
      }
      throw new Error(`unexpected request ${init?.method} ${url}`);
    });

    const wrapper = mount(ApprovalsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    expect(wrapper.find('[data-testid="approvals-empty"]').exists()).toBe(true);

    await wrapper.find('[data-testid="tab-executions"]').trigger('click');
    await flushPromises();
    expect(wrapper.find('[data-testid="execution-item-wxe-1"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="execution-idempotency-wxe-1"]').text())
      .toContain('apr-1');
    expect(wrapper.find('[data-testid="execution-item-wxe-1"]').text()).toContain('timeout');
    expect(wrapper.find('[data-testid="execution-item-wxe-1"]').text()).not.toContain('arguments');

    await wrapper.find('[data-testid="execution-status-filter"]').setValue('unknown_outcome');
    await wrapper.find('[data-testid="execution-filter-apply"]').trigger('click');
    await flushPromises();
    expect(fetchMock.mock.calls.some(([input]) =>
      String(input).includes('status=unknown_outcome'))).toBe(true);

    await wrapper.find('[data-testid="execution-resolve-wxe-1"]').trigger('click');
    await flushPromises();
    expect(wrapper.find('[data-testid="execution-resolve-dialog"]').exists()).toBe(true);
    await wrapper.find('[data-testid="execution-resolve-note"]').setValue('checked upstream order');
    await wrapper.find('[data-testid="execution-resolve-submit"]').trigger('click');
    await flushPromises();

    expect(wrapper.find('[data-testid="execution-notice"]').text()).toContain('已记录核销结论');
    expect(wrapper.find('[data-testid="execution-resolution-wxe-1"]').text())
      .toContain('checked upstream order');
    expect(wrapper.find('[data-testid="execution-resolve-wxe-1"]').exists()).toBe(false);
    expect(wrapper.find('[data-testid="execution-resolve-dialog"]').exists()).toBe(false);
  });

  it('refreshes the execution ledger and shows a conflict when a resolution conclusion changed', async () => {
    let ledgerCalls = 0;
    installFetch((url, init) => {
      if (url === '/console/api/approvals/token') {
        return jsonResponse({
          token: 'embed-token',
          expiresAt: new Date(Date.now() + 900_000).toISOString(),
          externalUserId: 'approver-1',
        });
      }
      if (url.endsWith('/v1/approvals/pending?limit=50')) {
        return jsonResponse([]);
      }
      if (url.startsWith('/console/api/approvals/executions?')) {
        ledgerCalls += 1;
        return jsonResponse({
          items: [ledgerCalls > 1
            ? {
                ...unknownExecution,
                status: 'resolved_failed',
                resolvedBy: 'other-approver',
                resolvedAt: '2026-12-29T08:06:00Z',
                resolutionNote: 'another conclusion',
              }
            : unknownExecution],
          nextCursor: null,
        });
      }
      if (url === '/console/api/approvals/executions/wxe-1/resolve' && init?.method === 'POST') {
        return jsonResponse({
          code: 'conflict',
          message: 'Execution was already resolved with the opposite conclusion',
        }, 409);
      }
      throw new Error(`unexpected request ${init?.method} ${url}`);
    });

    const wrapper = mount(ApprovalsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    await wrapper.find('[data-testid="tab-executions"]').trigger('click');
    await flushPromises();
    await wrapper.find('[data-testid="execution-resolve-wxe-1"]').trigger('click');
    await flushPromises();
    await wrapper.find('[data-testid="execution-resolve-note"]').setValue('my conclusion');
    await wrapper.find('[data-testid="execution-resolve-submit"]').trigger('click');
    await flushPromises();

    expect(wrapper.find('[data-testid="execution-error"]').text())
      .toContain('already resolved with the opposite conclusion');
    expect(wrapper.find('[data-testid="execution-resolution-wxe-1"]').text())
      .toContain('another conclusion');
    expect(wrapper.find('[data-testid="execution-resolve-dialog"]').exists()).toBe(false);
  });
});
