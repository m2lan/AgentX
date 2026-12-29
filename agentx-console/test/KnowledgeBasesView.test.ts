import { flushPromises, mount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { KnowledgeBase } from '../src/api/types';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRouter: () => ({ push }),
}));
const api = vi.hoisted(() => ({
  listKnowledgeBases: vi.fn(),
  createKnowledgeBase: vi.fn(),
  archiveKnowledgeBase: vi.fn(),
  restoreKnowledgeBase: vi.fn(),
}));
vi.mock('../src/api/console', () => api);

import KnowledgeBasesView from '../src/views/KnowledgeBasesView.vue';
import { session } from '../src/stores/session';

function base(overrides: Partial<KnowledgeBase> = {}): KnowledgeBase {
  return {
    kbId: 'kb_1',
    name: 'Orders',
    description: 'Order handbook',
    status: 'ACTIVE',
    maxParentChars: 1200,
    maxChildChars: 350,
    overlapChars: 40,
    allowedRoles: [],
    embeddingModel: 'contract-embedding',
    revision: 1,
    createdAt: '2026-12-29T00:00:00Z',
    createdBy: 'admin',
    updatedAt: '2026-12-29T00:00:00Z',
    updatedBy: 'admin',
    ...overrides,
  };
}

describe('KnowledgeBasesView', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    session.admin = {
      username: 'admin',
      tenantId: 'tenant-a',
      workspaceId: 'workspace-1',
      csrfToken: 'csrf-1',
      expiresAt: '2026-12-30T00:00:00Z',
      approvalEntryAvailable: false,
      roles: ['platform_admin'],
    };
    api.listKnowledgeBases.mockResolvedValue({ items: [], nextCursor: null });
    api.createKnowledgeBase.mockResolvedValue(base());
  });

  it('shows an empty state and creates a knowledge base', async () => {
    const wrapper = mount(KnowledgeBasesView, {
      global: { stubs: { RouterLink: true } },
    });
    await flushPromises();
    expect(wrapper.find('[data-testid="knowledge-empty"]').exists()).toBe(true);

    await wrapper.find('[data-testid="knowledge-create-toggle"]').trigger('click');
    await wrapper.find('[data-testid="knowledge-create-name"]').setValue('Orders');
    await wrapper.find('[data-testid="knowledge-create-submit"]').trigger('click');
    await flushPromises();

    expect(api.createKnowledgeBase).toHaveBeenCalledWith(
      expect.objectContaining({ name: 'Orders', maxParentChars: 1200 }),
      'csrf-1',
    );
    expect(wrapper.find('[data-testid="knowledge-row-kb_1"]').exists()).toBe(true);
  });

  it('passes nextCursor when loading more knowledge bases without duplicating rows', async () => {
    api.listKnowledgeBases
      .mockResolvedValueOnce({
        items: [base({ kbId: 'kb_1', name: 'Orders' })],
        nextCursor: 'cur_1',
      })
      .mockResolvedValueOnce({
        items: [base({ kbId: 'kb_2', name: 'Policies' })],
        nextCursor: null,
      });

    const wrapper = mount(KnowledgeBasesView, {
      global: { stubs: { RouterLink: true } },
    });
    await flushPromises();

    expect(api.listKnowledgeBases).toHaveBeenNthCalledWith(1, 100, undefined);
    expect(wrapper.find('[data-testid="knowledge-more"]').exists()).toBe(true);

    await wrapper.find('[data-testid="knowledge-more"]').trigger('click');
    await flushPromises();

    expect(api.listKnowledgeBases).toHaveBeenNthCalledWith(2, 100, 'cur_1');
    expect(wrapper.findAll('tbody tr')).toHaveLength(2);
    expect(wrapper.find('[data-testid="knowledge-row-kb_1"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="knowledge-row-kb_2"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="knowledge-more"]').exists()).toBe(false);
  });
});
