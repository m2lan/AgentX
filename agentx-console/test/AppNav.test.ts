import { flushPromises, shallowMount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('vue-router', () => ({
  useRoute: () => ({ name: 'workbench', fullPath: '/' }),
  useRouter: () => ({ push: vi.fn() }),
}));

import App from '../src/App.vue';
import { session } from '../src/stores/session';

function mountApp() {
  return shallowMount(App, {
    global: {
      stubs: {
        RouterLink: { template: '<a><slot /></a>' },
        RouterView: true,
      },
    },
  });
}

describe('console role navigation', () => {
  beforeEach(() => {
    session.approver = null;
    session.adminLoaded = true;
  });

  it('shows the operation-log entry to auditors and hides it from approver-only admins', async () => {
    session.admin = {
      username: 'auditor-a',
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      expiresAt: '2026-12-29T09:00:00Z',
      approvalEntryAvailable: true,
      roles: ['auditor'],
      csrfToken: 'csrf',
    } as never;
    const auditor = mountApp();
    await flushPromises();
    expect(auditor.find('[data-testid="nav-audit"]').exists()).toBe(true);
    expect(auditor.find('[data-testid="nav-access-policy"]').exists()).toBe(true);
    expect(auditor.find('[data-testid="nav-agents"]').exists()).toBe(true);
    expect(auditor.text()).toContain('审计员');

    session.admin = {
      username: 'approver-admin',
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      expiresAt: '2026-12-29T09:00:00Z',
      approvalEntryAvailable: true,
      roles: ['approver'],
      csrfToken: 'csrf',
    } as never;
    const approver = mountApp();
    await flushPromises();
    expect(approver.find('[data-testid="nav-audit"]').exists()).toBe(false);
    expect(approver.find('[data-testid="nav-access-policy"]').exists()).toBe(false);
    expect(approver.find('[data-testid="nav-agents"]').exists()).toBe(true);
    expect(approver.text()).toContain('审批人');
  });
});
