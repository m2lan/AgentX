import { flushPromises, mount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: {} }),
  useRouter: () => ({ push }),
}));

const api = vi.hoisted(() => ({
  listConsoleAudit: vi.fn(),
}));
vi.mock('../src/api/console', () => api);

import OperationLogView from '../src/views/OperationLogView.vue';
import { session } from '../src/stores/session';

const entry = {
  auditId: 'aud_1',
  username: 'workspace-admin-a',
  tenantId: 'tenant-a',
  workspaceId: 'workspace-1',
  roles: ['workspace_admin'],
  action: 'agent.publish',
  targetType: 'agent',
  targetId: 'agent-a',
  result: 'success',
  occurredAt: '2026-12-29T08:00:00Z',
};

describe('OperationLogView', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    session.admin = {
      username: 'auditor-a',
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      roles: ['auditor'],
      expiresAt: '2026-12-29T09:00:00Z',
      approvalEntryAvailable: true,
      csrfToken: 'csrf',
    } as never;
    api.listConsoleAudit.mockResolvedValue({ items: [entry], nextCursor: null });
  });

  it('renders the read-only audit attributes and supports keyset load more', async () => {
    api.listConsoleAudit
      .mockResolvedValueOnce({ items: [entry], nextCursor: 'cursor-1' })
      .mockResolvedValueOnce({ items: [{ ...entry, auditId: 'aud_2', action: 'agent.create' }], nextCursor: null });
    const wrapper = mount(OperationLogView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();

    const row = wrapper.find('[data-testid="audit-item-aud_1"]');
    expect(row.exists()).toBe(true);
    expect(row.text()).toContain('发布版本');
    expect(row.text()).toContain('workspace-admin-a');
    expect(row.text()).toContain('workspace_admin');
    expect(row.text()).toContain('agent-a');
    expect(row.text()).toContain('success');
    expect(wrapper.find('[data-testid="audit-refresh"]').exists()).toBe(true);
    expect(wrapper.find('button.danger').exists()).toBe(false);

    await wrapper.find('[data-testid="audit-load-more"]').trigger('click');
    await flushPromises();
    expect(api.listConsoleAudit).toHaveBeenLastCalledWith(50, 'cursor-1');
    expect(wrapper.find('[data-testid="audit-item-aud_2"]').text()).toContain('创建 Agent');
  });

  it('shows an empty state without management actions', async () => {
    api.listConsoleAudit.mockResolvedValue({ items: [], nextCursor: null });
    const wrapper = mount(OperationLogView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    expect(wrapper.find('[data-testid="audit-empty"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="audit-refresh"]').exists()).toBe(true);
  });
});
