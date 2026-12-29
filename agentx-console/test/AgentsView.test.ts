import { flushPromises, shallowMount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: {} }),
  useRouter: () => ({ push }),
}));

const api = vi.hoisted(() => ({
  getWorkspace: vi.fn(),
  listAgents: vi.fn(),
  createAgent: vi.fn(),
}));
vi.mock('../src/api/console', () => api);

import AgentsView from '../src/views/AgentsView.vue';
import { ConsoleApiError } from '../src/api/http';
import { session } from '../src/stores/session';

const workspace = {
  username: 'admin',
  tenantId: 'tenant-a',
  workspaceId: 'workspace-1',
  modelOptions: ['default'],
  modelDetails: [
    { ref: 'default', displayName: 'Default Model', description: 'General model' },
  ],
  connectors: {
    httpEnabled: true,
    httpReadOnlyTools: 1,
    httpWriteTools: 0,
    mcpEnabled: false,
    mcpReadOnlyTools: 0,
    mcpWriteTools: 0,
  },
  health: { databaseReachable: true, checkedAt: '2026-12-28T08:00:00Z' },
  approvalEntryAvailable: true,
};

describe('AgentsView', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    session.admin = {
      username: 'admin', tenantId: 'tenant-a', workspaceId: 'workspace-1',
      csrfToken: 'csrf-1', expiresAt: '2026-12-29T00:00:00Z',
      approvalEntryAvailable: true,
    };
    api.getWorkspace.mockResolvedValue(workspace);
    api.listAgents.mockResolvedValue({ items: [], nextCursor: null });
  });

  it('shows an empty list state', async () => {
    const wrapper = shallowMount(AgentsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    expect(wrapper.find('[data-testid="agents-empty"]').text()).toContain('还没有 Agent');
  });

  it('shows a retryable failure state', async () => {
    api.listAgents.mockRejectedValue(new ConsoleApiError(500, 'internal_error', 'List failed'));
    const wrapper = shallowMount(AgentsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    expect(wrapper.find('[data-testid="agents-error"]').text()).toContain('List failed');
    expect(wrapper.find('[data-testid="agents-error"] button').exists()).toBe(true);
  });

  it('creates a draft with the logged-in CSRF token and opens it', async () => {
    api.createAgent.mockResolvedValue({ agentId: 'agent-a' });
    const wrapper = shallowMount(AgentsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    await wrapper.find('[data-testid="toggle-create"]').trigger('click');
    expect(wrapper.find('[data-testid="create-agent-form"]').exists()).toBe(true);
    await wrapper.find('[data-testid="create-agent-id"]').setValue('agent-a');
    await wrapper.find('[data-testid="create-agent-name"]').setValue('Support');
    await wrapper.find('[data-testid="create-agent-prompt"]').setValue('You are support');
    await wrapper.find('[data-testid="create-agent-form"]').trigger('submit');
    await flushPromises();
    expect(api.createAgent).toHaveBeenCalledWith(expect.objectContaining({
      agentId: 'agent-a',
      name: 'Support',
      systemPrompt: 'You are support',
      modelRef: 'default',
      tools: [],
    }), 'csrf-1');
    expect(push).toHaveBeenCalledWith('/agents/agent-a');
  });

  it('describes the selected model and creates a draft with the second modelRef', async () => {
    api.getWorkspace.mockResolvedValue({
      ...workspace,
      modelOptions: ['default', 'fast'],
      modelDetails: [
        { ref: 'default', displayName: 'Default Model', description: 'General model' },
        { ref: 'fast', displayName: 'Fast Model', description: 'Low latency model' },
      ],
    });
    api.createAgent.mockResolvedValue({ agentId: 'agent-fast' });
    const wrapper = shallowMount(AgentsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    await wrapper.find('[data-testid="toggle-create"]').trigger('click');
    expect(wrapper.find('[data-testid="create-agent-model"]').text())
      .toContain('Fast Model（fast）');
    await wrapper.find('[data-testid="create-agent-model"]').setValue('fast');
    expect(wrapper.find('[data-testid="create-agent-model-description"]').text())
      .toContain('Low latency model');
    await wrapper.find('[data-testid="create-agent-id"]').setValue('agent-fast');
    await wrapper.find('[data-testid="create-agent-name"]').setValue('Fast support');
    await wrapper.find('[data-testid="create-agent-prompt"]').setValue('Be fast');
    await wrapper.find('[data-testid="create-agent-form"]').trigger('submit');
    await flushPromises();
    expect(api.createAgent).toHaveBeenCalledWith(expect.objectContaining({
      modelRef: 'fast',
    }), 'csrf-1');
  });

  it('hides the create button from a read-only auditor', async () => {
    session.admin = {
      username: 'auditor-a', tenantId: 'tenant-a', workspaceId: 'workspace-1',
      csrfToken: 'csrf-1', expiresAt: '2026-12-29T00:00:00Z',
      approvalEntryAvailable: true, roles: ['auditor'],
    } as never;
    const wrapper = shallowMount(AgentsView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    expect(wrapper.find('[data-testid="agents-refresh"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="toggle-create"]').exists()).toBe(false);
  });
});
