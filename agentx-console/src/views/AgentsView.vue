<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import {
  createAgent,
  getWorkspace,
  listAgents,
} from '../api/console';
import { ConsoleApiError } from '../api/http';
import type { AgentSummary, WorkspaceView } from '../api/types';
import { session } from '../stores/session';

const router = useRouter();
const agents = ref<AgentSummary[]>([]);
const nextCursor = ref<string | null>(null);
const workspace = ref<WorkspaceView | null>(null);
const loading = ref(true);
const loadingMore = ref(false);
const error = ref('');
const formError = ref('');
const creating = ref(false);
const showCreate = ref(false);
const form = reactive({
  agentId: '',
  name: '',
  description: '',
  systemPrompt: '',
  modelRef: '',
});

const modelOptions = computed(() => workspace.value?.modelOptions ?? []);
const modelDetails = computed(() => workspace.value?.modelDetails ?? []);
const canManageAgents = computed(() => {
  const roles = session.admin?.roles;
  return roles === undefined
    || roles.some((role) => role === 'platform_admin' || role === 'workspace_admin');
});
const selectedModelDescription = computed(() => modelDetails.value
  .find((item) => item.ref === form.modelRef)?.description ?? '');

function modelLabel(ref: string): string {
  const item = modelDetails.value.find((model) => model.ref === ref);
  return item ? `${item.displayName}（${ref}）` : ref;
}

function handleAuthError(caught: unknown): boolean {
  if (caught instanceof ConsoleApiError && caught.status === 401) {
    session.admin = null;
    void router.push('/login');
    return true;
  }
  return false;
}

async function load(reset = true): Promise<void> {
  if (reset) {
    loading.value = true;
    error.value = '';
  } else {
    loadingMore.value = true;
  }
  try {
    if (!workspace.value) {
      workspace.value = await getWorkspace();
      if (!form.modelRef) {
        form.modelRef = workspace.value.modelOptions[0] ?? 'default';
      }
    }
    const page = await listAgents(50, reset ? undefined : nextCursor.value ?? undefined);
    agents.value = reset ? page.items : [...agents.value, ...page.items];
    nextCursor.value = page.nextCursor;
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = caught instanceof ConsoleApiError ? caught.message : 'Agent 列表加载失败';
  } finally {
    loading.value = false;
    loadingMore.value = false;
  }
}

async function submitCreate(): Promise<void> {
  formError.value = '';
  if (!form.agentId.trim() || !form.name.trim() || !form.systemPrompt.trim()) {
    formError.value = 'Agent 标识、名称和系统提示词不能为空';
    return;
  }
  if (!session.admin) {
    await router.push('/login');
    return;
  }
  creating.value = true;
  try {
    const created = await createAgent({
      agentId: form.agentId.trim(),
      name: form.name.trim(),
      description: form.description,
      systemPrompt: form.systemPrompt,
      modelRef: form.modelRef || 'default',
      tools: [],
    }, session.admin.csrfToken);
    await router.push(`/agents/${encodeURIComponent(created.agentId)}`);
  } catch (caught) {
    if (handleAuthError(caught)) return;
    if (caught instanceof ConsoleApiError) {
      formError.value = caught.status === 409
        ? `Agent 标识 ${form.agentId.trim()} 已存在，请换一个标识`
        : caught.message;
    } else {
      formError.value = '创建草稿失败';
    }
  } finally {
    creating.value = false;
  }
}

function openAgent(agentId: string): void {
  void router.push(`/agents/${encodeURIComponent(agentId)}`);
}

onMounted(() => { void load(true); });
</script>

<template>
  <div data-testid="agents-page">
    <header class="page-heading">
      <div>
        <h1>Agent 管理</h1>
        <p class="subtitle">创建草稿、发布不可变版本，并在真实运行链路中调试。</p>
      </div>
      <div class="actions">
        <button type="button" data-testid="agents-refresh" :disabled="loading" @click="load(true)">刷新列表</button>
        <button v-if="canManageAgents" type="button" class="primary" data-testid="toggle-create" @click="showCreate = !showCreate">
          新建 Agent
        </button>
      </div>
    </header>
    <div v-if="showCreate && canManageAgents" class="modal-backdrop" @click.self="showCreate = false">
      <section class="modal" role="dialog" aria-modal="true" aria-label="新建 Agent">
        <div class="modal-head">
          <h2>新建 Agent</h2>
          <button type="button" class="link-button" @click="showCreate = false">关闭</button>
        </div>
        <form data-testid="create-agent-form" @submit.prevent="submitCreate">
          <p class="muted small form-note">草稿按修订号保存；发布后生成不可变版本，后续编辑只影响新草稿。</p>
          <p v-if="formError" class="notice error" role="alert" data-testid="create-agent-error">{{ formError }}</p>
          <div class="form-row">
            <div>
              <label for="new-agent-id">Agent 标识</label>
              <input
                id="new-agent-id"
                v-model="form.agentId"
                type="text"
                title="例如 orders-assistant"
                data-testid="create-agent-id"
              />
              <span class="muted small field-hint">字母/数字开头，可含 . _ -，最长 64 字符</span>
            </div>
            <div>
              <label for="new-agent-name">名称</label>
              <input id="new-agent-name" v-model="form.name" type="text" data-testid="create-agent-name" />
            </div>
            <div>
              <label for="new-agent-model">模型引用</label>
              <select id="new-agent-model" v-model="form.modelRef" data-testid="create-agent-model">
                <option v-for="model in modelOptions" :key="model" :value="model">{{ modelLabel(model) }}</option>
                <option v-if="modelOptions.length === 0" value="default">default</option>
              </select>
              <span
                v-if="selectedModelDescription"
                class="muted small field-hint"
                data-testid="create-agent-model-description"
              >{{ selectedModelDescription }}</span>
            </div>
          </div>
          <label for="new-agent-description">描述</label>
          <input id="new-agent-description" v-model="form.description" type="text" data-testid="create-agent-description" />
          <label for="new-agent-prompt">系统提示词</label>
          <textarea id="new-agent-prompt" v-model="form.systemPrompt" data-testid="create-agent-prompt"></textarea>
          <div class="actions form-actions">
            <button type="button" :disabled="creating" @click="showCreate = false">取消</button>
            <button type="submit" class="primary" :disabled="creating" data-testid="create-agent-submit">
              {{ creating ? '创建中…' : '创建草稿' }}
            </button>
          </div>
        </form>
      </section>
    </div>

    <section class="panel">
      <div class="panel-head">
        <h2>Agent 列表</h2>
        <span class="muted small">{{ agents.length }} 个</span>
      </div>
      <div v-if="loading" class="empty-state" data-testid="agents-loading">正在加载…</div>
      <p v-else-if="error" class="notice error" role="alert" data-testid="agents-error">
        {{ error }}
        <button type="button" class="link-button" @click="load(true)">重试</button>
      </p>
      <div v-else-if="agents.length === 0" class="empty-state" data-testid="agents-empty">
        当前工作区还没有 Agent。点击右上角“新建 Agent”创建第一个草稿。
      </div>
      <div v-else data-testid="agents-list">
        <table>
          <thead>
            <tr>
              <th>标识</th>
              <th>名称</th>
              <th>草稿修订</th>
              <th>已发布版本</th>
              <th>状态</th>
              <th>最近修改</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="agent in agents" :key="agent.agentId" :data-testid="`agent-row-${agent.agentId}`">
              <td class="mono">{{ agent.agentId }}</td>
              <td>{{ agent.name }}</td>
              <td>{{ agent.revision }}</td>
              <td>{{ agent.publishedVersion === null ? '—' : 'v' + agent.publishedVersion }}</td>
              <td>
                <span v-if="agent.status === 'archived'" class="badge danger">已归档</span>
                <span v-if="agent.publishedVersion === null" class="badge warn">尚未发布</span>
                <span v-else-if="agent.unpublishedChanges" class="badge warn">有未发布更改</span>
                <span v-else class="badge ok">已同步</span>
              </td>
              <td class="small muted">{{ agent.updatedAt }} · {{ agent.updatedBy }}</td>
              <td>
                <button type="button" @click="openAgent(agent.agentId)">打开</button>
              </td>
            </tr>
          </tbody>
        </table>
        <div v-if="nextCursor" class="actions">
          <button type="button" :disabled="loadingMore" data-testid="agents-load-more" @click="load(false)">
            {{ loadingMore ? '加载中…' : '加载更多' }}
          </button>
        </div>
      </div>
    </section>
  </div>
</template>
