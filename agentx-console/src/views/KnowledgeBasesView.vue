<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import {
  archiveKnowledgeBase,
  createKnowledgeBase,
  listKnowledgeBases,
  restoreKnowledgeBase,
} from '../api/console';
import { ConsoleApiError } from '../api/http';
import type { KnowledgeBase } from '../api/types';
import { session } from '../stores/session';

const router = useRouter();
const items = ref<KnowledgeBase[]>([]);
const nextCursor = ref<string | null>(null);
const loading = ref(true);
const saving = ref(false);
const error = ref('');
const notice = ref('');
const showCreate = ref(false);
const form = reactive({
  name: '',
  description: '',
  maxParentChars: 1200,
  maxChildChars: 350,
  overlapChars: 40,
  roles: '',
});
const canWrite = computed(() => {
  const roles = session.admin?.roles;
  return roles === undefined
    || roles.some((role) => role === 'platform_admin' || role === 'workspace_admin');
});
const csrf = computed(() => session.admin?.csrfToken ?? '');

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

async function load(reset = false): Promise<void> {
  const cursor = reset ? undefined : (nextCursor.value ?? undefined);
  loading.value = true;
  error.value = '';
  if (reset) {
    items.value = [];
    nextCursor.value = null;
  }
  try {
    const page = await listKnowledgeBases(100, cursor);
    items.value = reset ? page.items : [...items.value, ...page.items];
    nextCursor.value = page.nextCursor;
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  } finally {
    loading.value = false;
  }
}

async function create(): Promise<void> {
  error.value = '';
  notice.value = '';
  if (!form.name.trim()) {
    error.value = '请输入知识库名称';
    return;
  }
  saving.value = true;
  try {
    const created = await createKnowledgeBase({
      name: form.name.trim(),
      description: form.description.trim(),
      maxParentChars: Number(form.maxParentChars),
      maxChildChars: Number(form.maxChildChars),
      overlapChars: Number(form.overlapChars),
      allowedRoles: form.roles.split(',').map((role) => role.trim()).filter(Boolean),
    }, csrf.value);
    items.value = [created, ...items.value];
    form.name = '';
    form.description = '';
    form.roles = '';
    showCreate.value = false;
    notice.value = '知识库已创建';
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  } finally {
    saving.value = false;
  }
}

async function toggleArchive(item: KnowledgeBase): Promise<void> {
  error.value = '';
  notice.value = '';
  try {
    const updated = item.status === 'ACTIVE'
      ? await archiveKnowledgeBase(item.kbId, csrf.value)
      : await restoreKnowledgeBase(item.kbId, csrf.value);
    const index = items.value.findIndex((candidate) => candidate.kbId === item.kbId);
    if (index >= 0) items.value.splice(index, 1, updated);
  } catch (caught) {
    if (handleAuth(caught)) return;
    error.value = describe(caught);
  }
}

onMounted(() => { void load(true); });
</script>

<template>
  <section class="panel" data-testid="knowledge-bases-view">
    <div class="panel-head">
      <h2>知识库</h2>
      <div class="actions">
        <button
          v-if="canWrite"
          type="button"
          class="primary"
          data-testid="knowledge-create-toggle"
          @click="showCreate = !showCreate"
        >{{ showCreate ? '取消' : '新建知识库' }}</button>
        <button type="button" data-testid="knowledge-refresh" :disabled="loading" @click="load(true)">
          {{ loading ? '加载中…' : '刷新' }}
        </button>
      </div>
    </div>
    <p class="muted small">管理企业文档，治理结构化分块，并为企业 Agent 提供可核查的知识检索。</p>
    <p v-if="error" class="notice error" role="alert" data-testid="knowledge-error">{{ error }}</p>
    <p v-if="notice" class="notice ok" data-testid="knowledge-notice">{{ notice }}</p>
    <div v-if="showCreate && canWrite" class="subpanel" data-testid="knowledge-create-form">
      <label for="kb-name">名称</label>
      <input id="kb-name" v-model="form.name" data-testid="knowledge-create-name" maxlength="200" />
      <label for="kb-description">说明</label>
      <textarea id="kb-description" v-model="form.description" data-testid="knowledge-create-description"></textarea>
      <div class="chips">
        <label>父块字符 <input v-model.number="form.maxParentChars" type="number" min="200" max="8000" /></label>
        <label>子块字符 <input v-model.number="form.maxChildChars" type="number" min="50" max="8000" /></label>
        <label>重叠字符 <input v-model.number="form.overlapChars" type="number" min="0" max="4000" /></label>
      </div>
      <label for="kb-roles">允许角色（逗号分隔，留空表示不限）</label>
      <input id="kb-roles" v-model="form.roles" data-testid="knowledge-create-roles" />
      <div class="actions">
        <button type="button" class="primary" data-testid="knowledge-create-submit" :disabled="saving" @click="create">
          {{ saving ? '创建中…' : '创建' }}
        </button>
      </div>
    </div>
    <p v-if="!loading && items.length === 0" class="muted" data-testid="knowledge-empty">尚未创建知识库。</p>
    <table v-else>
      <thead>
        <tr><th>名称</th><th>状态</th><th>角色</th><th>嵌入模型</th><th>更新时间</th><th></th></tr>
      </thead>
      <tbody>
        <tr v-for="item in items" :key="item.kbId" :data-testid="`knowledge-row-${item.kbId}`">
          <td>
            <router-link :to="`/knowledge-bases/${item.kbId}`" :data-testid="`knowledge-open-${item.kbId}`">
              {{ item.name }}
            </router-link>
            <div class="muted small">{{ item.description }}</div>
          </td>
          <td><span class="badge">{{ item.status }}</span></td>
          <td class="small">{{ item.allowedRoles.length ? item.allowedRoles.join(', ') : '不限' }}</td>
          <td class="mono small">{{ item.embeddingModel }}</td>
          <td class="small muted">{{ item.updatedAt }}</td>
          <td>
            <button
              v-if="canWrite"
              type="button"
              :data-testid="`knowledge-${item.status === 'ACTIVE' ? 'archive' : 'restore'}-${item.kbId}`"
              @click="toggleArchive(item)"
            >{{ item.status === 'ACTIVE' ? '归档' : '恢复' }}</button>
          </td>
        </tr>
      </tbody>
    </table>
    <div v-if="nextCursor" class="actions">
      <button type="button" data-testid="knowledge-more" @click="load(false)">加载更多</button>
    </div>
  </section>
</template>
