import { flushPromises, mount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type {
  KnowledgeBase,
  KnowledgeChunk,
  KnowledgeDocument,
} from '../src/api/types';

const push = vi.fn();
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { kbId: 'kb_1' } }),
  useRouter: () => ({ push }),
}));
const api = vi.hoisted(() => ({
  getKnowledgeBase: vi.fn(),
  listKnowledgeChunks: vi.fn(),
  listKnowledgeDocuments: vi.fn(),
  reindexKnowledgeChunk: vi.fn(),
  reindexKnowledgeDocument: vi.fn(),
  retryKnowledgeDocument: vi.fn(),
  searchKnowledgeBase: vi.fn(),
  updateKnowledgeChunk: vi.fn(),
  updateKnowledgeBase: vi.fn(),
  uploadKnowledgeDocument: vi.fn(),
}));
vi.mock('../src/api/console', () => api);

import KnowledgeBaseDetailView from '../src/views/KnowledgeBaseDetailView.vue';
import { session } from '../src/stores/session';
import { ConsoleApiError } from '../src/api/http';

const base: KnowledgeBase = {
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
};
const document: KnowledgeDocument = {
  documentId: 'doc_1',
  kbId: 'kb_1',
  filename: 'orders.md',
  mimeType: 'text/markdown',
  sizeBytes: 20,
  contentSha256: 'sha',
  status: 'READY',
  errorCode: null,
  attemptCount: 1,
  createdAt: '2026-12-29T00:00:00Z',
  updatedAt: '2026-12-29T00:00:00Z',
  indexedAt: '2026-12-29T00:00:00Z',
};
const chunk: KnowledgeChunk = {
  chunkId: 'chk_1',
  documentId: 'doc_1',
  parentChunkId: 'parent_1',
  chunkIndex: 0,
  headingPath: 'Orders',
  locator: 'line:1-2',
  content: 'order status',
  tokenEstimate: 2,
  enabled: true,
  contentSha256: 'sha',
  createdAt: '2026-12-29T00:00:00Z',
  updatedAt: '2026-12-29T00:00:00Z',
};

describe('KnowledgeBaseDetailView', () => {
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
    api.getKnowledgeBase.mockResolvedValue(base);
    api.listKnowledgeDocuments.mockResolvedValue({ items: [document], nextCursor: null });
    api.listKnowledgeChunks.mockResolvedValue({ items: [chunk], nextCursor: null });
    api.updateKnowledgeChunk.mockResolvedValue({ ...chunk, enabled: false });
    api.searchKnowledgeBase.mockResolvedValue({
      contextChars: 20,
      hits: [{
        documentId: 'doc_1',
        documentName: 'orders.md',
        chunkId: 'chk_1',
        parentChunkId: 'parent_1',
        headingPath: 'Orders',
        locator: 'line:1-2',
        bm25Score: 1,
        vectorScore: 0.8,
        rrfScore: 0.9,
        rerankScore: null,
        excerpt: 'order status',
        context: '<img src=x onerror=alert(1)>',
      }],
    });
  });

  it('toggles a chunk and renders search hits as plain text', async () => {
    const wrapper = mount(KnowledgeBaseDetailView, {
      global: { stubs: { RouterLink: true } },
    });
    await flushPromises();
    expect(wrapper.find('[data-testid="knowledge-doc-doc_1"]').exists()).toBe(true);

    const chunkButton = wrapper.findAll('button')
      .find((button) => button.text() === '分块');
    await chunkButton!.trigger('click');
    await flushPromises();
    await wrapper.find('[data-testid="knowledge-chunk-toggle-chk_1"]').trigger('click');
    await flushPromises();
    expect(api.updateKnowledgeChunk).toHaveBeenCalledWith(
      'kb_1', 'doc_1', 'chk_1', { enabled: false }, 'csrf-1');

    await wrapper.find('[data-testid="knowledge-search-tab"]').trigger('click');
    await wrapper.find('[data-testid="knowledge-search-query"]').setValue('orders');
    await wrapper.find('[data-testid="knowledge-search-submit"]').trigger('click');
    await flushPromises();
    const hit = wrapper.find('[data-testid="knowledge-search-hit-0"]');
    expect(hit.text()).toContain('<img src=x onerror=alert(1)>');
    expect(hit.find('img').exists()).toBe(false);
  });

  it('submits metadata with expectedRevision and syncs the returned revision', async () => {
    api.updateKnowledgeBase.mockResolvedValue({
      ...base,
      name: 'Orders v2',
      maxParentChars: 1500,
      allowedRoles: ['auditor', 'approver'],
      revision: 2,
    });
    const wrapper = mount(KnowledgeBaseDetailView, {
      global: { stubs: { RouterLink: true } },
    });
    await flushPromises();
    await wrapper.find('[data-testid="knowledge-meta-name"]').setValue('Orders v2');
    await wrapper.find('[data-testid="knowledge-meta-description"]').setValue('Updated handbook');
    await wrapper.find('[data-testid="knowledge-meta-max-parent"]').setValue('1500');
    await wrapper.find('[data-testid="knowledge-meta-max-child"]').setValue('420');
    await wrapper.find('[data-testid="knowledge-meta-overlap"]').setValue('30');
    await wrapper.find('[data-testid="knowledge-meta-roles"]').setValue('auditor, approver');
    await wrapper.find('[data-testid="knowledge-meta-form"]').trigger('submit');
    await flushPromises();

    expect(api.updateKnowledgeBase).toHaveBeenCalledWith('kb_1', {
      name: 'Orders v2',
      description: 'Updated handbook',
      maxParentChars: 1500,
      maxChildChars: 420,
      overlapChars: 30,
      allowedRoles: ['auditor', 'approver'],
      expectedRevision: 1,
    }, 'csrf-1');
    expect((wrapper.find('[data-testid="knowledge-meta-name"]').element as HTMLInputElement).value)
      .toBe('Orders v2');
    expect(wrapper.find('[data-testid="knowledge-meta-notice"]').text()).toContain('已保存');
    expect(wrapper.text()).toContain('当前修订 2');
  });

  it('keeps local metadata input on 409 and prompts to refresh', async () => {
    api.updateKnowledgeBase.mockRejectedValue(
      new ConsoleApiError(409, 'conflict', 'Knowledge base revision conflict'));
    const wrapper = mount(KnowledgeBaseDetailView, {
      global: { stubs: { RouterLink: true } },
    });
    await flushPromises();
    await wrapper.find('[data-testid="knowledge-meta-name"]').setValue('Local unsaved edit');
    await wrapper.find('[data-testid="knowledge-meta-form"]').trigger('submit');
    await flushPromises();

    expect((wrapper.find('[data-testid="knowledge-meta-name"]').element as HTMLInputElement).value)
      .toBe('Local unsaved edit');
    expect(wrapper.find('[data-testid="knowledge-meta-error"]').text()).toContain('刷新');
    expect(wrapper.find('[data-testid="knowledge-meta-conflict"]').exists()).toBe(true);
    expect(api.getKnowledgeBase).toHaveBeenCalledTimes(1);

    await wrapper.find('[data-testid="knowledge-meta-refresh"]').trigger('click');
    await flushPromises();
    expect(api.getKnowledgeBase).toHaveBeenCalledTimes(2);
    expect((wrapper.find('[data-testid="knowledge-meta-name"]').element as HTMLInputElement).value)
      .toBe('Orders');
  });

  it('hides metadata save and disables fields for read-only console roles', async () => {
    session.admin = { ...session.admin!, roles: ['auditor'] };
    const wrapper = mount(KnowledgeBaseDetailView, {
      global: { stubs: { RouterLink: true } },
    });
    await flushPromises();
    expect(wrapper.find('[data-testid="knowledge-save-meta"]').exists()).toBe(false);
    expect((wrapper.find('[data-testid="knowledge-meta-name"]').element as HTMLInputElement).disabled)
      .toBe(true);
  });
});
