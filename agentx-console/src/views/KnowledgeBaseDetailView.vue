<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
  getKnowledgeBase,
  listKnowledgeChunks,
  listKnowledgeDocuments,
  reindexKnowledgeChunk,
  reindexKnowledgeDocument,
  retryKnowledgeDocument,
  searchKnowledgeBase,
  updateKnowledgeChunk,
  updateKnowledgeBase,
  uploadKnowledgeDocument,
} from '../api/console';
import { ConsoleApiError } from '../api/http';
import type {
  KnowledgeBase,
  KnowledgeChunk,
  KnowledgeDocument,
  KnowledgeSearchHit,
} from '../api/types';
import { session } from '../stores/session';

const route = useRoute();
const router = useRouter();
const kbId = computed(() => String(route.params.kbId));
const base = ref<KnowledgeBase | null>(null);
const documents = ref<KnowledgeDocument[]>([]);
const chunks = ref<KnowledgeChunk[]>([]);
const selectedDocumentId = ref('');
const activeTab = ref<'documents' | 'chunks' | 'search'>('documents');
const loading = ref(true);
const busy = ref(false);
const uploading = ref(false);
const error = ref('');
const notice = ref('');
const editingChunkId = ref('');
const editingContent = ref('');
const searchHits = ref<KnowledgeSearchHit[]>([]);
const contextChars = ref(0);
const metaSaving = ref(false);
const metaError = ref('');
const metaConflict = ref(false);
const metaNotice = ref('');
const meta = reactive({
  name: '',
  description: '',
  maxParentChars: 1200,
  maxChildChars: 350,
  overlapChars: 40,
  allowedRoles: '',
  expectedRevision: 0,
});
const search = reactive({
  query: '',
  topK: 5,
  minScore: 0,
  maxContextChars: 4000,
  roles: '',
});
let pollTimer: number | undefined;
const canWrite = computed(() => {
  const roles = session.admin?.roles ?? [];
  return roles.some((role) => role === 'platform_admin' || role === 'workspace_admin');
});
const csrf = computed(() => session.admin?.csrfToken ?? '');
const activeDocument = computed(() => documents.value
  .find((document) => document.documentId === selectedDocumentId.value) ?? null);
const hasActiveDocuments = computed(() => documents.value.some((document) =>
  ['PENDING', 'PARSING', 'CHUNKING', 'INDEXING'].includes(document.status)));

function handleAuth(caught: unknown): boolean {
  if (caught instanceof ConsoleApiError && caught.status === 401) {
    session.admin = null;
    void router.push('/login');
    return true;
  }
  return false;
}

function describe(caught: unknown): string {
  return caught instanceof ConsoleApiError ? caught.message : '知识库操作失败';
}

function syncMeta(baseValue: KnowledgeBase): void {
  meta.name = baseValue.name;
  meta.description = baseValue.description;
  meta.maxParentChars = baseValue.maxParentChars;
  meta.maxChildChars = baseValue.maxChildChars;
  meta.overlapChars = baseValue.overlapChars;
  meta.allowedRoles = baseValue.allowedRoles.join(', ');
  meta.expectedRevision = baseValue.revision;
}

async function refreshMetadata(): Promise<void> {
  metaError.value = '';
  metaNotice.value = '';
  metaConflict.value = false;
  try {
    const latest = await getKnowledgeBase(kbId.value);
    base.value = latest;
    syncMeta(latest);
    metaNotice.value = '已加载最新元数据';
  } catch (caught) {
    if (handleAuth(caught)) return;
    metaError.value = describe(caught);
  }
}

async function saveMetadata(): Promise<void> {
  metaError.value = '';
  metaNotice.value = '';
  metaConflict.value = false;
  if (!canWrite.value) return;
  if (!meta.name.trim()) {
    metaError.value = '知识库名称不能为空';
    return;
  }
  metaSaving.value = true;
  try {
    const updated = await updateKnowledgeBase(kbId.value, {
      name: meta.name.trim(),
      description: meta.description,
      maxParentChars: Number(meta.maxParentChars),
      maxChildChars: Number(meta.maxChildChars),
      overlapChars: Number(meta.overlapChars),
      allowedRoles: meta.allowedRoles
        .split(',').map((role) => role.trim()).filter(Boolean),
      expectedRevision: meta.expectedRevision,
    }, csrf.value);
    base.value = updated;
    syncMeta(updated);
    metaNotice.value = '知识库元数据已保存';
  } catch (caught) {
    if (handleAuth(caught)) return;
    if (caught instanceof ConsoleApiError && caught.status === 409) {
      metaConflict.value = true;
      metaError.value = '知识库元数据已被其他会话修改，当前输入已保留，请刷新后重试';
    } else {
      metaError.value = describe(caught);
    }
  } finally {
    metaSaving.value = false;
  }
}

function clearPoll(): void {
  if (pollTimer !== undefined) {
    window.clearTimeout(pollTimer);
    pollTimer = undefined;
  }
}

function schedulePoll(): void {
  clearPoll();
  if (!hasActiveDocuments.value) return;
  pollTimer = window.setTimeout(() => { void reloadDocuments(); }, 1500);
}

async function loadAll(): Promise<void> {
  loading.value = true;
  error.value = '';
  try {
    base.value = await getKnowledgeBase(kbId.value);
    syncMeta(base.value);
    metaError.value = '';
    metaNotice.value = '';
    metaConflict.value = false;
    const page = await listKnowledgeDocuments(kbId.value, 100);
    documents.value = page.items;
    schedulePoll();
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  } finally {
    loading.value = false;
  }
}

async function reloadDocuments(): Promise<void> {
  try {
    const page = await listKnowledgeDocuments(kbId.value, 100);
    documents.value = page.items;
    schedulePoll();
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  }
}

async function uploadFile(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  if (!file) return;
  error.value = '';
  notice.value = '';
  uploading.value = true;
  try {
    const uploaded = await uploadKnowledgeDocument(kbId.value, file, csrf.value);
    notice.value = `已上传 ${uploaded.filename}，等待异步入库`;
    input.value = '';
    await reloadDocuments();
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  } finally {
    uploading.value = false;
  }
}

async function retry(document: KnowledgeDocument): Promise<void> {
  await documentAction(() => retryKnowledgeDocument(
    kbId.value, document.documentId, csrf.value), '已重新排队入库');
}

async function reindex(document: KnowledgeDocument): Promise<void> {
  await documentAction(() => reindexKnowledgeDocument(
    kbId.value, document.documentId, csrf.value), '已重新触发文档索引');
}

async function documentAction(
  action: () => Promise<KnowledgeDocument>,
  message: string,
): Promise<void> {
  error.value = '';
  notice.value = '';
  busy.value = true;
  try {
    await action();
    notice.value = message;
    await reloadDocuments();
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  } finally {
    busy.value = false;
  }
}

async function openChunks(document: KnowledgeDocument): Promise<void> {
  error.value = '';
  notice.value = '';
  selectedDocumentId.value = document.documentId;
  activeTab.value = 'chunks';
  await loadChunks();
}

async function loadChunks(): Promise<void> {
  if (!selectedDocumentId.value) return;
  try {
    const page = await listKnowledgeChunks(
      kbId.value, selectedDocumentId.value, { limit: 200 });
    chunks.value = page.items;
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  }
}

async function toggleChunk(chunk: KnowledgeChunk): Promise<void> {
  error.value = '';
  try {
    const updated = await updateKnowledgeChunk(
      kbId.value, chunk.documentId, chunk.chunkId,
      { enabled: !chunk.enabled }, csrf.value);
    replaceChunk(updated);
    notice.value = updated.enabled ? '分块已启用并重算索引' : '分块已禁用并移出检索';
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  }
}

function startEdit(chunk: KnowledgeChunk): void {
  editingChunkId.value = chunk.chunkId;
  editingContent.value = chunk.content;
}

async function saveChunk(chunk: KnowledgeChunk): Promise<void> {
  error.value = '';
  try {
    const updated = await updateKnowledgeChunk(
      kbId.value, chunk.documentId, chunk.chunkId,
      { content: editingContent.value }, csrf.value);
    replaceChunk(updated);
    editingChunkId.value = '';
    notice.value = '分块内容已保存并重算索引';
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  }
}

async function reindexChunk(chunk: KnowledgeChunk): Promise<void> {
  error.value = '';
  try {
    await reindexKnowledgeChunk(
      kbId.value, chunk.documentId, chunk.chunkId, csrf.value);
    notice.value = '分块索引已重算';
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  }
}

function replaceChunk(updated: KnowledgeChunk): void {
  const index = chunks.value.findIndex((chunk) => chunk.chunkId === updated.chunkId);
  if (index >= 0) chunks.value.splice(index, 1, updated);
}

async function runSearch(): Promise<void> {
  error.value = '';
  notice.value = '';
  if (!search.query.trim()) {
    error.value = '请输入检索问题';
    return;
  }
  busy.value = true;
  try {
    const result = await searchKnowledgeBase(kbId.value, {
      query: search.query.trim(),
      topK: Number(search.topK),
      minScore: Number(search.minScore),
      maxContextChars: Number(search.maxContextChars),
      roles: search.roles.split(',').map((role) => role.trim()).filter(Boolean),
    }, csrf.value);
    searchHits.value = result.hits;
    contextChars.value = result.contextChars;
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  } finally {
    busy.value = false;
  }
}

onMounted(() => { void loadAll(); });
onBeforeUnmount(clearPoll);
</script>

<template>
  <section class="panel" data-testid="knowledge-detail-view">
    <div class="panel-head">
      <h2>{{ base?.name ?? '知识库' }}</h2>
      <router-link to="/knowledge-bases" class="link-button">返回列表</router-link>
    </div>
    <p v-if="base" class="muted small">
      {{ base.description }} · {{ base.status }} · {{ base.embeddingModel }}
    </p>
    <p v-if="error" class="notice error" role="alert" data-testid="knowledge-error">{{ error }}</p>
    <p v-if="notice" class="notice ok" data-testid="knowledge-notice">{{ notice }}</p>

    <form
      v-if="base"
      class="subpanel"
      data-testid="knowledge-meta-form"
      @submit.prevent="saveMetadata"
    >
      <h4>知识库元数据</h4>
      <p class="muted small">
        当前修订 {{ base.revision }} · 仅平台管理员/工作区管理员可修改
      </p>
      <p v-if="metaError" class="notice error" role="alert">
        <span data-testid="knowledge-meta-error">{{ metaError }}</span>
        <span v-if="metaConflict" data-testid="knowledge-meta-conflict">
          （请刷新后重试）
        </span>
      </p>
      <p v-if="metaNotice" class="notice ok" data-testid="knowledge-meta-notice">{{ metaNotice }}</p>
      <label for="knowledge-meta-name">名称</label>
      <input
        id="knowledge-meta-name"
        v-model="meta.name"
        data-testid="knowledge-meta-name"
        :disabled="!canWrite || metaSaving"
      />
      <label for="knowledge-meta-description">说明</label>
      <input
        id="knowledge-meta-description"
        v-model="meta.description"
        data-testid="knowledge-meta-description"
        :disabled="!canWrite || metaSaving"
      />
      <div class="chips">
        <label>
          父块最大字符
          <input
            v-model.number="meta.maxParentChars"
            type="number"
            min="1"
            data-testid="knowledge-meta-max-parent"
            :disabled="!canWrite || metaSaving"
          />
        </label>
        <label>
          子块最大字符
          <input
            v-model.number="meta.maxChildChars"
            type="number"
            min="1"
            data-testid="knowledge-meta-max-child"
            :disabled="!canWrite || metaSaving"
          />
        </label>
        <label>
          重叠字符
          <input
            v-model.number="meta.overlapChars"
            type="number"
            min="0"
            data-testid="knowledge-meta-overlap"
            :disabled="!canWrite || metaSaving"
          />
        </label>
      </div>
      <label for="knowledge-meta-roles">允许角色（逗号分隔）</label>
      <input
        id="knowledge-meta-roles"
        v-model="meta.allowedRoles"
        data-testid="knowledge-meta-roles"
        :disabled="!canWrite || metaSaving"
      />
      <div class="actions">
        <button
          v-if="canWrite"
          type="submit"
          class="primary"
          data-testid="knowledge-save-meta"
          :disabled="metaSaving"
        >
          {{ metaSaving ? '保存中…' : '保存元数据' }}
        </button>
        <button
          v-if="metaError"
          type="button"
          data-testid="knowledge-meta-refresh"
          :disabled="metaSaving"
          @click="refreshMetadata"
        >
          刷新
        </button>
      </div>
    </form>

    <div class="chips">
      <button type="button" data-testid="knowledge-documents-tab" @click="activeTab = 'documents'">文档</button>
      <button type="button" data-testid="knowledge-chunks-tab" @click="activeTab = 'chunks'">分块检视</button>
      <button type="button" data-testid="knowledge-search-tab" @click="activeTab = 'search'">检索测试</button>
    </div>

    <template v-if="activeTab === 'documents'">
      <div v-if="canWrite" class="actions">
        <label for="knowledge-upload">上传文档</label>
        <input
          id="knowledge-upload"
          type="file"
          accept=".md,.markdown,.txt,.json,.csv,.pdf,.docx"
          data-testid="knowledge-upload-input"
          :disabled="uploading"
          @change="uploadFile"
        />
        <span v-if="uploading" class="badge warn">上传中…</span>
      </div>
      <p v-if="!loading && documents.length === 0" class="muted" data-testid="knowledge-docs-empty">暂无文档。</p>
      <table v-else>
        <thead><tr><th>文件</th><th>状态</th><th>尝试</th><th>错误码</th><th>更新时间</th><th></th></tr></thead>
        <tbody>
          <tr v-for="document in documents" :key="document.documentId" :data-testid="`knowledge-doc-${document.documentId}`">
            <td>{{ document.filename }} <span class="muted small">{{ document.mimeType }}</span></td>
            <td><span class="badge" :data-testid="`knowledge-doc-status-${document.documentId}`">{{ document.status }}</span></td>
            <td>{{ document.attemptCount }}</td>
            <td class="small">{{ document.errorCode ?? '—' }}</td>
            <td class="small muted">{{ document.updatedAt }}</td>
            <td class="actions">
              <button type="button" @click="openChunks(document)">分块</button>
              <button v-if="canWrite && document.status === 'FAILED'" type="button" :disabled="busy" @click="retry(document)">重试</button>
              <button v-if="canWrite && (document.status === 'READY' || document.status === 'FAILED')" type="button" :disabled="busy" @click="reindex(document)">重建索引</button>
            </td>
          </tr>
        </tbody>
      </table>
    </template>

    <template v-else-if="activeTab === 'chunks'">
      <p v-if="!selectedDocumentId" class="muted" data-testid="knowledge-chunks-empty">请先在文档列表选择“分块”。</p>
      <template v-else>
        <h4>分块 · {{ activeDocument?.filename }}</h4>
        <p v-if="chunks.length === 0" class="muted">该文档暂无已生成分块。</p>
        <div
          v-for="chunk in chunks"
          :key="chunk.chunkId"
          class="subpanel"
          :data-testid="`knowledge-chunk-${chunk.chunkId}`"
        >
          <div class="chips">
            <span class="chip mono">#{{ chunk.chunkIndex }}</span>
            <span class="badge">{{ chunk.parentChunkId ? '子块' : '父块' }}</span>
            <span class="badge" :class="chunk.enabled ? 'ok' : 'warn'">{{ chunk.enabled ? '启用' : '禁用' }}</span>
            <span class="small">{{ chunk.headingPath }}</span>
            <span class="small mono">{{ chunk.locator }}</span>
          </div>
          <textarea
            v-if="editingChunkId === chunk.chunkId"
            v-model="editingContent"
            :data-testid="`knowledge-chunk-edit-${chunk.chunkId}`"
          ></textarea>
          <pre v-else>{{ chunk.content }}</pre>
          <div v-if="canWrite" class="actions">
            <button type="button" :data-testid="`knowledge-chunk-toggle-${chunk.chunkId}`" @click="toggleChunk(chunk)">
              {{ chunk.enabled ? '禁用' : '启用' }}
            </button>
            <template v-if="editingChunkId === chunk.chunkId">
              <button type="button" class="primary" :data-testid="`knowledge-chunk-save-${chunk.chunkId}`" @click="saveChunk(chunk)">保存并重算</button>
              <button type="button" @click="editingChunkId = ''">取消</button>
            </template>
            <template v-else>
              <button type="button" :data-testid="`knowledge-chunk-edit-toggle-${chunk.chunkId}`" @click="startEdit(chunk)">编辑</button>
              <button type="button" @click="reindexChunk(chunk)">重算索引</button>
            </template>
          </div>
        </div>
      </template>
    </template>

    <template v-else>
      <div class="subpanel" data-testid="knowledge-search-panel">
        <label for="knowledge-search-query">检索问题</label>
        <input id="knowledge-search-query" v-model="search.query" data-testid="knowledge-search-query" />
        <div class="chips">
          <label>TopK <input v-model.number="search.topK" type="number" min="1" max="20" data-testid="knowledge-search-topk" /></label>
          <label>最低分 <input v-model.number="search.minScore" type="number" min="0" max="1" step="0.05" /></label>
          <label>上下文预算 <input v-model.number="search.maxContextChars" type="number" min="256" max="20000" /></label>
        </div>
        <label for="knowledge-search-roles">测试角色（逗号分隔，留空使用当前管理员角色）</label>
        <input id="knowledge-search-roles" v-model="search.roles" />
        <div class="actions">
          <button type="button" class="primary" data-testid="knowledge-search-submit" :disabled="busy" @click="runSearch">
            {{ busy ? '检索中…' : '执行只读检索' }}
          </button>
          <span class="muted small">使用字符数：{{ contextChars }}</span>
        </div>
        <p v-if="searchHits.length === 0" class="muted" data-testid="knowledge-search-empty">暂无命中。</p>
        <div
          v-for="(hit, index) in searchHits"
          :key="hit.chunkId"
          class="subpanel"
          :data-testid="`knowledge-search-hit-${index}`"
        >
          <div class="chips">
            <strong>{{ hit.documentName }}</strong>
            <span class="small">{{ hit.headingPath }}</span>
            <span class="mono small">{{ hit.locator }}</span>
            <span class="badge">final {{ (hit.rerankScore ?? hit.rrfScore).toFixed(3) }}</span>
          </div>
          <p class="small muted">BM25 {{ hit.bm25Score.toFixed(3) }} · 向量 {{ hit.vectorScore.toFixed(3) }} · RRF {{ hit.rrfScore.toFixed(3) }}</p>
          <p>{{ hit.excerpt }}</p>
          <pre>{{ hit.context }}</pre>
        </div>
      </div>
    </template>
  </section>
</template>
