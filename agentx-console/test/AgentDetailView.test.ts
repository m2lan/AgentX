import { flushPromises, shallowMount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { AgentView } from '../src/api/types';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { agentId: 'agent-a' } }),
  useRouter: () => ({ push }),
}));

const api = vi.hoisted(() => ({
  getAgent: vi.fn(),
  getWorkspace: vi.fn(),
  listAgentVersions: vi.fn(),
  listAgentTools: vi.fn(),
  updateAgentDraft: vi.fn(),
  publishAgent: vi.fn(),
  restoreAgentVersion: vi.fn(),
  archiveAgent: vi.fn(),
  restoreAgent: vi.fn(),
  issueDebugToken: vi.fn(),
  listKnowledgeBases: vi.fn(),
}));
vi.mock('../src/api/console', () => api);

import AgentDetailView from '../src/views/AgentDetailView.vue';
import { ConsoleApiError } from '../src/api/http';
import { session } from '../src/stores/session';

function agent(overrides: Partial<AgentView> = {}): AgentView {
  return {
    agentId: 'agent-a',
    draft: {
      name: 'Support',
      description: 'd',
      systemPrompt: 'Prompt v1',
      modelRef: 'default',
      tools: ['orders_read'],
      revision: 1,
      updatedAt: '2026-12-28T08:00:00Z',
      updatedBy: 'admin',
    },
    published: null,
    latestVersion: 0,
    publishedVersion: null,
    unpublishedChanges: false,
    createdAt: '2026-12-28T08:00:00Z',
    createdBy: 'admin',
    ...overrides,
  };
}

function mountView() {
  return shallowMount(AgentDetailView, {
    global: {
      stubs: { DebugPanel: true, RouterLink: true },
    },
  });
}

describe('AgentDetailView', () => {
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
    api.getAgent.mockResolvedValue(agent());
    api.getWorkspace.mockResolvedValue({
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
    });
    api.listAgentVersions.mockResolvedValue({ items: [] });
    api.listAgentTools.mockResolvedValue({
      items: [
        { name: 'orders_read', source: 'http', readOnly: true, bindable: true },
        { name: 'mcp_echo', source: 'mcp', readOnly: true, bindable: true },
        { name: 'refund_write', source: 'http', readOnly: false, bindable: false },
      ],
    });
    api.listKnowledgeBases.mockResolvedValue({ items: [], nextCursor: null });
    api.archiveAgent.mockResolvedValue(agent({ status: 'archived' }));
    api.restoreAgent.mockResolvedValue(agent({ status: 'active' }));
  });

  it('renders draft/published difference and disables write-tool binding', async () => {
    const published = {
      version: 2,
      sourceRevision: 1,
      name: 'Support',
      description: 'd',
      systemPrompt: 'Prompt v1',
      modelRef: 'default',
      tools: ['orders_read'],
      publishedAt: '2026-12-28T08:10:00Z',
      publishedBy: 'admin',
    };
    api.getAgent.mockResolvedValue(agent({
      published,
      publishedVersion: 2,
      latestVersion: 2,
      unpublishedChanges: false,
    }));
    api.listAgentVersions.mockResolvedValue({ items: [published] });
    const wrapper = mountView();
    await flushPromises();

    expect(wrapper.find('[data-testid="draft-revision"]').text()).toContain('1');
    expect(wrapper.find('[data-testid="published-badge"]').text()).toContain('v2');
    expect(wrapper.find('[data-testid="published-prompt"]').text()).toBe('Prompt v1');
    const writeTool = wrapper.find('[data-testid="tool-checkbox-refund_write"]')
      .element as HTMLInputElement;
    expect(writeTool.disabled).toBe(true);
    expect(wrapper.find('[data-testid="publish-button"]').attributes('disabled')).toBeDefined();
  });

  it('saves with the current revision and confirms publishing', async () => {
    api.updateAgentDraft.mockResolvedValue(agent({
      draft: { ...agent().draft, systemPrompt: 'Prompt v2', revision: 2 },
    }));
    api.publishAgent.mockResolvedValue({
      version: 1, sourceRevision: 2, name: 'Support', description: 'd',
      systemPrompt: 'Prompt v2', modelRef: 'default', tools: ['orders_read'],
      publishedAt: '2026-12-28T08:20:00Z', publishedBy: 'admin',
    });
    api.getAgent
      .mockResolvedValueOnce(agent())
      .mockResolvedValue(agent({
        draft: { ...agent().draft, systemPrompt: 'Prompt v2', revision: 2 },
        published: {
          version: 1, sourceRevision: 2, name: 'Support', description: 'd',
          systemPrompt: 'Prompt v2', modelRef: 'default', tools: ['orders_read'],
          publishedAt: '2026-12-28T08:20:00Z', publishedBy: 'admin',
        },
        publishedVersion: 1,
        latestVersion: 1,
      }));
    const wrapper = mountView();
    await flushPromises();

    await wrapper.find('[data-testid="agent-prompt"]').setValue('Prompt v2');
    expect(wrapper.find('[data-testid="dirty-hint"]').exists()).toBe(true);
    await wrapper.find('[data-testid="create-agent-form"]').exists();
    await wrapper.find('form').trigger('submit');
    await flushPromises();
    expect(api.updateAgentDraft).toHaveBeenCalledWith('agent-a', expect.objectContaining({
      revision: 1,
      systemPrompt: 'Prompt v2',
      tools: ['orders_read'],
    }), 'csrf-1');

    await wrapper.find('[data-testid="publish-button"]').trigger('click');
    expect(wrapper.find('[data-testid="publish-confirm-box"]').exists()).toBe(true);
    await wrapper.find('[data-testid="confirm-publish"]').trigger('click');
    await flushPromises();
    expect(api.publishAgent).toHaveBeenCalledWith('agent-a', 2, 'csrf-1');
    expect(wrapper.text()).toContain('已发布不可变版本 v1');
  });

  it('shows a reloadable conflict and preserves the local edit', async () => {
    api.updateAgentDraft.mockRejectedValue(new ConsoleApiError(
      409, 'conflict', 'Agent draft has been modified; reload and retry'));
    const wrapper = mountView();
    await flushPromises();
    await wrapper.find('[data-testid="agent-prompt"]').setValue('my local edit');
    await wrapper.find('form').trigger('submit');
    await flushPromises();

    expect(wrapper.find('[data-testid="conflict-banner"]').text())
      .toContain('其他窗口');
    expect((wrapper.find('[data-testid="agent-prompt"]').element as HTMLTextAreaElement).value)
      .toBe('my local edit');
    expect(wrapper.find('[data-testid="reload-conflict"]').exists()).toBe(true);
  });

  it('shows a request failure state when loading fails', async () => {
    api.getAgent.mockRejectedValue(new ConsoleApiError(500, 'internal_error', 'Internal error'));
    const wrapper = mountView();
    await flushPromises();
    expect(wrapper.find('[data-testid="agent-load-error"]').text()).toContain('Internal error');
  });

  it('shows an empty state when no connector tools are configured', async () => {
    api.listAgentTools.mockResolvedValue({ items: [] });
    const wrapper = mountView();
    await flushPromises();
    expect(wrapper.find('[data-testid="tools-empty"]').text()).toContain('没有匹配');
  });

  it('loads model options from workspace and submits selected modelRef', async () => {
    api.getWorkspace.mockResolvedValue({
      username: 'admin',
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      modelOptions: ['default', 'fast'],
      modelDetails: [
        { ref: 'default', displayName: 'Default Model', description: 'General model' },
        { ref: 'fast', displayName: 'Fast Model', description: 'Low latency model' },
      ],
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
    });
    const fastDraft = { ...agent().draft, modelRef: 'fast', revision: 2 };
    const fastVersion = {
      version: 1,
      sourceRevision: 2,
      name: 'Support',
      description: 'd',
      systemPrompt: 'Prompt v1',
      modelRef: 'fast',
      tools: ['orders_read'],
      publishedAt: '2026-12-28T08:20:00Z',
      publishedBy: 'admin',
    };
    api.updateAgentDraft.mockResolvedValue(agent({ draft: fastDraft }));
    api.publishAgent.mockResolvedValue(fastVersion);
    api.getAgent
      .mockResolvedValueOnce(agent())
      .mockResolvedValue(agent({
        draft: fastDraft,
        published: fastVersion,
        publishedVersion: 1,
        latestVersion: 1,
      }));
    api.listAgentVersions.mockResolvedValue({ items: [fastVersion] });
    const wrapper = mountView();
    await flushPromises();

    const options = wrapper.findAll('[data-testid="agent-model"] option')
      .map((item) => (item.element as HTMLOptionElement).value);
    expect(options).toEqual(['default', 'fast']);
    expect(wrapper.find('[data-testid="agent-model"]').text()).toContain('Fast Model（fast）');

    await wrapper.find('[data-testid="agent-model"]').setValue('fast');
    expect(wrapper.find('[data-testid="agent-model-description"]').text())
      .toContain('Low latency model');
    await wrapper.find('form').trigger('submit');
    await flushPromises();
    expect(api.updateAgentDraft).toHaveBeenCalledWith('agent-a', expect.objectContaining({
      revision: 1,
      modelRef: 'fast',
    }), 'csrf-1');

    await wrapper.find('[data-testid="publish-button"]').trigger('click');
    expect(wrapper.find('[data-testid="publish-confirm-box"]').exists()).toBe(true);
    await wrapper.find('[data-testid="confirm-publish"]').trigger('click');
    await flushPromises();
    expect(api.publishAgent).toHaveBeenCalledWith('agent-a', 2, 'csrf-1');
    await wrapper.find('[data-testid="tab-versions"]').trigger('click');
    await flushPromises();
    expect(wrapper.find('[data-testid="version-model-1"]').text()).toContain('fast');
  });

  it('lazily mounts DebugPanel and keeps it mounted across tab switches', async () => {
    const wrapper = mountView();
    await flushPromises();
    expect(wrapper.find('[data-testid="debug-tab"]').exists()).toBe(false);

    await wrapper.find('[data-testid="tab-debug"]').trigger('click');
    await flushPromises();
    const debugTab = wrapper.find('[data-testid="debug-tab"]');
    expect(debugTab.exists()).toBe(true);
    expect(debugTab.isVisible()).toBe(true);

    await wrapper.find('[data-testid="tab-config"]').trigger('click');
    await flushPromises();
    expect(wrapper.find('[data-testid="debug-tab"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="debug-tab"]').attributes('style')).toContain('display: none');
  });

  it('hides write and debug controls from a read-only auditor', async () => {
    session.admin = {
      username: 'auditor-a',
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      csrfToken: 'csrf-1',
      expiresAt: '2026-12-29T00:00:00Z',
      approvalEntryAvailable: true,
      roles: ['auditor'],
    } as never;
    const wrapper = mountView();
    await flushPromises();
    expect(wrapper.find('[data-testid="tab-config"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="tab-versions"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="save-draft"]').exists()).toBe(false);
    expect(wrapper.find('[data-testid="publish-button"]').exists()).toBe(false);
    expect(wrapper.find('[data-testid="tab-debug"]').exists()).toBe(false);
  });

  it('archives and restores an Agent only after a second confirmation', async () => {
    const wrapper = mountView();
    await flushPromises();
    expect(wrapper.find('[data-testid="agent-status"]').text()).toContain('活跃');
    await wrapper.find('[data-testid="archive-agent"]').trigger('click');
    expect(wrapper.find('[data-testid="lifecycle-confirm-box"]').exists()).toBe(true);
    expect(api.archiveAgent).not.toHaveBeenCalled();
    await wrapper.find('[data-testid="confirm-lifecycle"]').trigger('click');
    await flushPromises();
    expect(api.archiveAgent).toHaveBeenCalledWith('agent-a', 'csrf-1');
    expect(wrapper.find('[data-testid="agent-status"]').text()).toContain('已归档');

    await wrapper.find('[data-testid="restore-agent"]').trigger('click');
    expect(wrapper.find('[data-testid="lifecycle-confirm-box"]').text()).toContain('确认恢复');
    await wrapper.find('[data-testid="confirm-lifecycle"]').trigger('click');
    await flushPromises();
    expect(api.restoreAgent).toHaveBeenCalledWith('agent-a', 'csrf-1');
    expect(wrapper.find('[data-testid="agent-status"]').text()).toContain('活跃');
  });
});
