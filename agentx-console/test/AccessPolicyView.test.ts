import { flushPromises, mount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: {} }),
  useRouter: () => ({ push }),
}));

const api = vi.hoisted(() => ({
  getConnectorPolicy: vi.fn(),
  saveConnectorPolicyDraft: vi.fn(),
  publishConnectorPolicy: vi.fn(),
  rollbackConnectorPolicy: vi.fn(),
  simulateConnectorPolicy: vi.fn(),
}));
vi.mock('../src/api/console', () => api);

import AccessPolicyView from '../src/views/AccessPolicyView.vue';
import { ConsoleApiError } from '../src/api/http';
import { session } from '../src/stores/session';

const allowRule = {
  tool: 'orders_read',
  access: 'read',
  effect: 'deny',
  tenants: [],
  workspaces: [],
  agents: [],
  users: [],
  roles: [],
};

function policyView(overrides: Record<string, unknown> = {}) {
  return {
    state: {
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      draft: { defaultEffect: 'allow', rules: [] },
      revision: 1,
      latestVersion: 0,
      publishedVersion: null,
      unpublishedChanges: false,
      updatedAt: '2026-12-29T08:00:00Z',
      updatedBy: 'platform-a',
    },
    published: null,
    versions: [],
    ...overrides,
  };
}

describe('AccessPolicyView', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    session.admin = {
      username: 'platform-a',
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      expiresAt: '2026-12-29T09:00:00Z',
      approvalEntryAvailable: true,
      roles: ['platform_admin'],
      csrfToken: 'csrf-1',
    } as never;
  });

  it('saves a draft, publishes it and performs a read-only simulation', async () => {
    const saved = policyView({
      state: {
        ...policyView().state,
        draft: { defaultEffect: 'allow', rules: [allowRule] },
        revision: 2,
      },
    });
    const publishedVersion = {
      version: 1,
      sourceRevision: 2,
      policy: { defaultEffect: 'allow', rules: [allowRule] },
      publishedAt: '2026-12-29T08:10:00Z',
      publishedBy: 'platform-a',
    };
    const published = policyView({
      state: {
        ...saved.state,
        latestVersion: 1,
        publishedVersion: 1,
        unpublishedChanges: false,
      },
      published: publishedVersion,
      versions: [publishedVersion],
    });
    api.getConnectorPolicy.mockResolvedValue(policyView());
    api.saveConnectorPolicyDraft.mockResolvedValue(saved);
    api.publishConnectorPolicy.mockResolvedValue(published);
    api.simulateConnectorPolicy.mockResolvedValue({ allowed: false });

    const wrapper = mount(AccessPolicyView);
    await flushPromises();
    await wrapper.find('[data-testid="policy-rules"]').setValue(JSON.stringify([allowRule]));
    await wrapper.find('[data-testid="policy-save"]').trigger('click');
    await flushPromises();
    expect(api.saveConnectorPolicyDraft).toHaveBeenCalledWith(
      1,
      { defaultEffect: 'allow', rules: [allowRule] },
      'csrf-1',
    );
    await wrapper.find('[data-testid="policy-publish"]').trigger('click');
    await flushPromises();
    expect(api.publishConnectorPolicy).toHaveBeenCalledWith(2, 'csrf-1');
    expect(wrapper.find('[data-testid="policy-version-1"]').exists()).toBe(true);

    await wrapper.find('[data-testid="policy-simulate"]').trigger('click');
    await flushPromises();
    expect(api.simulateConnectorPolicy).toHaveBeenCalledWith(expect.objectContaining({
      candidate: { defaultEffect: 'allow', rules: [allowRule] },
      toolName: 'orders_read',
      access: 'read',
    }));
    expect(wrapper.find('[data-testid="policy-sim-result"]').text()).toContain('拒绝');
  });

  it('requires confirmation and appends a rollback version', async () => {
    const version2 = {
      version: 2,
      sourceRevision: 2,
      policy: { defaultEffect: 'allow', rules: [] },
      publishedAt: '2026-12-29T08:20:00Z',
      publishedBy: 'platform-a',
    };
    const version1 = {
      version: 1,
      sourceRevision: 1,
      policy: { defaultEffect: 'allow', rules: [allowRule] },
      publishedAt: '2026-12-29T08:10:00Z',
      publishedBy: 'platform-a',
    };
    api.getConnectorPolicy.mockResolvedValue(policyView({
      state: {
        ...policyView().state,
        revision: 2,
        latestVersion: 2,
        publishedVersion: 2,
        unpublishedChanges: false,
      },
      published: version2,
      versions: [version2, version1],
    }));
    api.rollbackConnectorPolicy.mockResolvedValue(policyView({
      state: {
        ...policyView().state,
        revision: 2,
        latestVersion: 3,
        publishedVersion: 3,
        unpublishedChanges: true,
      },
      published: {
        ...version1,
        version: 3,
        sourceRevision: 1,
        publishedAt: '2026-12-29T08:30:00Z',
      },
      versions: [
        { ...version1, version: 3, sourceRevision: 1 },
        version2,
        version1,
      ],
    }));
    const wrapper = mount(AccessPolicyView);
    await flushPromises();
    expect(wrapper.find('[data-testid="policy-rollback-2"]').exists()).toBe(false);
    await wrapper.find('[data-testid="policy-rollback-1"]').trigger('click');
    expect(wrapper.find('[data-testid="policy-rollback-confirm"]').exists()).toBe(true);
    expect(api.rollbackConnectorPolicy).not.toHaveBeenCalled();
    await wrapper.find('[data-testid="policy-rollback-confirm-button"]').trigger('click');
    await flushPromises();
    expect(api.rollbackConnectorPolicy).toHaveBeenCalledWith(1, 2, 'csrf-1');
    expect(wrapper.find('[data-testid="policy-version-3"]').exists()).toBe(true);
  });

  it('clears the admin session and redirects to login on 401 from policy actions', async () => {
    const version1 = {
      version: 1,
      sourceRevision: 1,
      policy: { defaultEffect: 'allow', rules: [allowRule] },
      publishedAt: '2026-12-29T08:10:00Z',
      publishedBy: 'platform-a',
    };
    const version2 = {
      version: 2,
      sourceRevision: 2,
      policy: { defaultEffect: 'allow', rules: [] },
      publishedAt: '2026-12-29T08:20:00Z',
      publishedBy: 'platform-a',
    };
    const seeded = policyView({
      state: {
        ...policyView().state,
        revision: 2,
        latestVersion: 2,
        publishedVersion: 2,
        unpublishedChanges: true,
      },
      published: version2,
      versions: [version2, version1],
    });
    const unauthorized = new ConsoleApiError(401, 'unauthenticated', 'Console session expired');

    const actions: Array<{
      setup: () => void;
      trigger: (wrapper: ReturnType<typeof mount>) => Promise<void>;
    }> = [
      {
        setup: () => api.saveConnectorPolicyDraft.mockRejectedValueOnce(unauthorized),
        trigger: async (w) => { await w.find('[data-testid="policy-save"]').trigger('click'); },
      },
      {
        setup: () => api.publishConnectorPolicy.mockRejectedValueOnce(unauthorized),
        trigger: async (w) => { await w.find('[data-testid="policy-publish"]').trigger('click'); },
      },
      {
        setup: () => api.rollbackConnectorPolicy.mockRejectedValueOnce(unauthorized),
        trigger: async (w) => {
          await w.find('[data-testid="policy-rollback-1"]').trigger('click');
          await w.find('[data-testid="policy-rollback-confirm-button"]').trigger('click');
        },
      },
      {
        setup: () => api.simulateConnectorPolicy.mockRejectedValueOnce(unauthorized),
        trigger: async (w) => { await w.find('[data-testid="policy-simulate"]').trigger('click'); },
      },
    ];

    for (const action of actions) {
      vi.clearAllMocks();
      session.admin = {
        username: 'platform-a',
        tenantId: 'tenant-a',
        workspaceId: 'workspace-1',
        expiresAt: '2026-12-29T09:00:00Z',
        approvalEntryAvailable: true,
        roles: ['platform_admin'],
        csrfToken: 'csrf-1',
      } as never;
      api.getConnectorPolicy.mockResolvedValue(seeded);
      action.setup();

      const wrapper = mount(AccessPolicyView);
      await flushPromises();
      await action.trigger(wrapper);
      await flushPromises();

      expect(session.admin).toBeNull();
      expect(push).toHaveBeenCalledWith('/login');
    }
  });
});
