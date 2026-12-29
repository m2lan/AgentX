import { flushPromises, mount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRouter: () => ({ push }),
}));

const api = vi.hoisted(() => ({
  getWorkspace: vi.fn(),
  listConnectorCatalog: vi.fn(),
}));
vi.mock('../src/api/console', () => api);

import WorkbenchView from '../src/views/WorkbenchView.vue';
import { session } from '../src/stores/session';

const workspaceFixture = {
  username: 'admin',
  tenantId: 'tenant-a',
  workspaceId: 'workspace-1',
  modelOptions: ['default'],
  connectors: {
    httpEnabled: true,
    httpReadOnlyTools: 1,
    httpWriteTools: 1,
    mcpEnabled: true,
    mcpReadOnlyTools: 1,
    mcpWriteTools: 0,
  },
  health: { databaseReachable: true, checkedAt: '2026-12-28T08:00:00Z' },
  approvalEntryAvailable: true,
};

describe('WorkbenchView', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    session.admin = {
      username: 'admin',
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      csrfToken: 'csrf-1',
      expiresAt: '2026-12-29T00:00:00Z',
      approvalEntryAvailable: true,
    };
    api.getWorkspace.mockResolvedValue(workspaceFixture);
    api.listConnectorCatalog.mockResolvedValue({
      items: [
        { name: 'orders_read', source: 'http', readOnly: true, bindable: true },
        { name: 'sdk_echo', source: 'mcp', readOnly: true, bindable: true },
        { name: 'refund_write', source: 'openapi', readOnly: false, bindable: false },
      ],
    });
  });

  it('renders workspace health, counts, and connector catalog', async () => {
    const wrapper = mount(WorkbenchView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();

    expect(wrapper.find('[data-testid="db-health"]').text()).toBe('可达');
    const rows = wrapper.findAll('[data-testid="workbench-tools-table"] tbody tr');
    expect(rows).toHaveLength(3);
    expect(wrapper.find('[data-testid="workbench-catalog"]').text()).toContain('orders_read');
    expect(wrapper.find('[data-testid="workbench-catalog"]').text()).toContain('MCP');
    expect(wrapper.find('[data-testid="workbench-catalog"]').text()).toContain('写（审批门禁）');
  });

  it('filters catalog by tool name and shows empty states', async () => {
    const wrapper = mount(WorkbenchView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();

    await wrapper.find('[data-testid="workbench-tool-search"]').setValue('echo');
    const filtered = wrapper.findAll('[data-testid="workbench-tools-table"] tbody tr');
    expect(filtered).toHaveLength(1);
    expect(filtered[0].text()).toContain('sdk_echo');

    await wrapper.find('[data-testid="workbench-tool-search"]').setValue('missing-tool');
    expect(wrapper.find('[data-testid="workbench-tools-empty"]').text())
      .toContain('没有匹配的连接器工具');

    api.listConnectorCatalog.mockResolvedValueOnce({ items: [] });
    await wrapper.find('[data-testid="workbench-tool-search"]').setValue('');
    await wrapper.find('[data-testid="workbench-refresh"]').trigger('click');
    await flushPromises();
    expect(wrapper.find('[data-testid="workbench-tools-empty"]').text())
      .toContain('未配置连接器工具');
  });
});
