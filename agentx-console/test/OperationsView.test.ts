import { flushPromises, mount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { OperationsOverview } from '../src/api/types';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRouter: () => ({ push }),
}));
const api = vi.hoisted(() => ({
  getOperationsOverview: vi.fn(),
}));
vi.mock('../src/api/console', () => api);

import OperationsView from '../src/views/OperationsView.vue';
import { ConsoleApiError } from '../src/api/http';
import { session } from '../src/stores/session';

const overview: OperationsOverview = {
  tenantId: 'tenant-a',
  workspaceId: 'workspace-1',
  database: { reachable: true, checkedAt: '2026-12-29T10:00:00Z' },
  runsByStatus: { queued: 1, failed: 2, succeeded: 3 },
  workers: { configuredConcurrency: 4, leasedRuns: 1, expiredLeases: 0, queuedRuns: 1 },
  approvalsByStatus: { pending: 2, approved: 1 },
  knowledgeDocumentsByStatus: { ready: 5, failed: 1 },
  alerts: {
    generatedAt: '2026-12-29T10:00:00Z',
    alerts: [{ name: 'failed-runs', value: 2, threshold: 0 }],
  },
  siemCursor: {
    cursorPresent: true,
    leaseActive: false,
    leaseUntil: null,
    updatedAt: '2026-12-29T09:59:00Z',
  },
  deliveries: [
    {
      channel: 'siem',
      systemScoped: false,
      lastStatus: 'FAILURE',
      lastAttemptAt: '2026-12-29T09:58:00Z',
      lastSuccessAt: '2026-12-29T09:50:00Z',
      consecutiveFailures: 2,
      lastErrorCode: 'HTTP_5XX',
    },
    {
      channel: 'alert_webhook',
      systemScoped: true,
      lastStatus: 'SUCCESS',
      lastAttemptAt: '2026-12-29T09:57:00Z',
      lastSuccessAt: '2026-12-29T09:57:00Z',
      consecutiveFailures: 0,
      lastErrorCode: null,
    },
  ],
  cost: {
    from: '2026-12-28T10:00:00Z',
    to: '2026-12-29T10:00:00Z',
    events: 4,
    models: [{
      modelName: 'default',
      currency: 'USD',
      events: 4,
      inputTokens: 100,
      outputTokens: 20,
      inputCost: 1,
      outputCost: 0.5,
      totalCost: 1.5,
    }],
    totalByCurrency: { USD: 1.5 },
  },
};

describe('OperationsView', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    session.approver = null;
    session.adminLoaded = true;
    session.admin = {
      username: 'auditor-a',
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      csrfToken: 'csrf',
      expiresAt: '2026-12-30T00:00:00Z',
      approvalEntryAvailable: false,
      roles: ['auditor'],
    };
    api.getOperationsOverview.mockResolvedValue(overview);
  });

  it('renders scoped counters, alerts, delivery health and cost', async () => {
    const wrapper = mount(OperationsView);
    await flushPromises();

    expect(api.getOperationsOverview).toHaveBeenCalledTimes(1);
    expect(wrapper.find('[data-testid="operations-view"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="operations-scope"]').text())
      .toContain('tenant-a/workspace-1');
    expect(wrapper.find('[data-testid="operations-database"]').text()).toContain('健康');
    expect(wrapper.find('[data-testid="operations-runs"]').text()).toContain('失败：2');
    expect(wrapper.find('[data-testid="operations-workers"]').text()).toContain('活跃租约：1');
    expect(wrapper.find('[data-testid="operations-approvals"]').text()).toContain('待审批：2');
    expect(wrapper.find('[data-testid="operations-knowledge"]').text()).toContain('就绪：5');
    expect(wrapper.find('[data-testid="operations-alerts"]').text())
      .toContain('failed-runs：2 / 阈值 0');
    expect(wrapper.find('[data-testid="operations-siem-cursor"]').text()).toContain('游标存在：是');
    expect(wrapper.find('[data-testid="operations-deliveries"]').text()).toContain('siem');
    expect(wrapper.find('[data-testid="operations-deliveries"]').text()).toContain('HTTP_5XX');
    expect(wrapper.find('[data-testid="operations-deliveries"]').text()).toContain('alert_webhook');
    expect(wrapper.find('[data-testid="operations-cost"]').text()).toContain('USD 1.5');
  });

  it('redirects to /login on 401 and clears the admin session', async () => {
    api.getOperationsOverview.mockRejectedValue(
      new ConsoleApiError(401, 'unauthenticated', 'Console authentication required'));
    const wrapper = mount(OperationsView);
    await flushPromises();

    expect(push).toHaveBeenCalledWith('/login');
    expect(session.admin).toBeNull();
    expect(wrapper.find('[data-testid="operations-view"]').exists()).toBe(true);
  });

  it('shows a safe error message without redirecting for other failures', async () => {
    api.getOperationsOverview.mockRejectedValue(
      new ConsoleApiError(500, 'internal_error', '运维概览暂不可用'));
    const wrapper = mount(OperationsView);
    await flushPromises();

    expect(push).not.toHaveBeenCalled();
    expect(session.admin).not.toBeNull();
    expect(wrapper.find('[data-testid="operations-error"]').text()).toContain('运维概览暂不可用');
  });
});
