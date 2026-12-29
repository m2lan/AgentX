<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
  archiveAgent,
  getAgent,
  getWorkspace,
  listAgentTools,
  listAgentVersions,
  listKnowledgeBases,
  publishAgent,
  restoreAgent,
  restoreAgentVersion,
  updateAgentDraft,
} from '../api/console';
import { ConsoleApiError } from '../api/http';
import type {
  AgentVersion,
  AgentView,
  KnowledgeBase,
  ToolCatalogItem,
} from '../api/types';
import DebugPanel from '../components/DebugPanel.vue';
import { session } from '../stores/session';

const route = useRoute();
const router = useRouter();
const agentId = computed(() => String(route.params.agentId));
const agent = ref<AgentView | null>(null);
const versions = ref<AgentVersion[]>([]);
const catalog = ref<ToolCatalogItem[]>([]);
const knowledgeBases = ref<KnowledgeBase[]>([]);
const modelOptions = ref<string[]>(['default']);
const modelDetails = ref<{ ref: string; displayName: string; description: string }[]>([]);
const canManageAgents = computed(() => {
  const roles = session.admin?.roles;
  return roles === undefined
    || roles.some((role) => role === 'platform_admin' || role === 'workspace_admin');
});
const toolQuery = ref('');
const loading = ref(true);
const error = ref('');
const notice = ref('');
const conflict = ref('');
const saving = ref(false);
const publishing = ref(false);
const restoring = ref(false);
const pendingLifecycle = ref<'archive' | 'restore' | null>(null);
const lifecycleBusy = ref(false);
const confirmingPublish = ref(false);
const pendingRestore = ref<number | null>(null);
const activeTab = ref<'config' | 'versions' | 'debug'>('config');
const debugMounted = ref(false);
const form = reactive({
  name: '',
  description: '',
  systemPrompt: '',
  modelRef: 'default',
  tools: [] as string[],
  knowledgeBaseIds: [] as string[],
  knowledgeTopK: 5,
  knowledgeMinScore: 0,
  knowledgeMaxContextChars: 4000,
});

const availableModels = computed(() => {
  const options = [...modelOptions.value];
  if (form.modelRef && !options.includes(form.modelRef)) {
    options.push(form.modelRef);
  }
  return options.length > 0 ? options : ['default'];
});
const selectedModelDescription = computed(() => modelDetails.value
  .find((item) => item.ref === form.modelRef)?.description ?? '');

function modelLabel(ref: string): string {
  const item = modelDetails.value.find((model) => model.ref === ref);
  return item ? `${item.displayName}（${ref}）` : ref;
}

function selectTab(tab: 'config' | 'versions' | 'debug'): void {
  activeTab.value = tab;
  if (tab === 'debug') {
    debugMounted.value = true;
  }
}

const filteredCatalog = computed(() => {
  const needle = toolQuery.value.trim().toLowerCase();
  if (!needle) return catalog.value;
  return catalog.value.filter((item) => item.name.toLowerCase().includes(needle));
});
const unavailableBound = computed(() => {
  const bindable = new Set(catalog.value.filter((item) => item.bindable).map((item) => item.name));
  return form.tools.filter((name) => !bindable.has(name));
});
const dirty = computed(() => {
  if (!agent.value) return false;
  const draft = agent.value.draft;
  return form.name !== draft.name
    || form.description !== draft.description
    || form.systemPrompt !== draft.systemPrompt
    || form.modelRef !== draft.modelRef
    || JSON.stringify([...form.tools].sort()) !== JSON.stringify([...draft.tools].sort())
    || JSON.stringify([...form.knowledgeBaseIds].sort())
      !== JSON.stringify([...(draft.knowledgeBaseIds ?? [])].sort())
    || form.knowledgeTopK !== (draft.knowledgeTopK ?? 5)
    || form.knowledgeMinScore !== (draft.knowledgeMinScore ?? 0)
    || form.knowledgeMaxContextChars !== (draft.knowledgeMaxContextChars ?? 4000);
});
const canPublish = computed(() => {
  if (!agent.value || dirty.value || saving.value || publishing.value) return false;
  return agent.value.publishedVersion === null || agent.value.unpublishedChanges;
});
const csrfToken = computed(() => session.admin?.csrfToken ?? '');

function handleAuthError(caught: unknown): boolean {
  if (caught instanceof ConsoleApiError && caught.status === 401) {
    session.admin = null;
    void router.push('/login');
    return true;
  }
  return false;
}

function applyAgent(next: AgentView): void {
  agent.value = next;
  form.name = next.draft.name;
  form.description = next.draft.description;
  form.systemPrompt = next.draft.systemPrompt;
  form.modelRef = next.draft.modelRef;
  form.tools = [...next.draft.tools];
  form.knowledgeBaseIds = [...(next.draft.knowledgeBaseIds ?? [])];
  form.knowledgeTopK = next.draft.knowledgeTopK ?? 5;
  form.knowledgeMinScore = next.draft.knowledgeMinScore ?? 0;
  form.knowledgeMaxContextChars = next.draft.knowledgeMaxContextChars ?? 4000;
}

async function loadData(resetNotice = true): Promise<void> {
  loading.value = true;
  error.value = '';
  conflict.value = '';
  if (resetNotice) notice.value = '';
  try {
    const [detail, versionList, tools, workspace, bases] = await Promise.all([
      getAgent(agentId.value),
      listAgentVersions(agentId.value),
      listAgentTools(agentId.value),
      getWorkspace(),
      listKnowledgeBases(200),
    ]);
    applyAgent(detail);
    versions.value = versionList.items;
    catalog.value = tools.items;
    modelOptions.value = workspace?.modelOptions?.length
      ? workspace.modelOptions
      : ['default'];
    modelDetails.value = workspace?.modelDetails ?? [];
    knowledgeBases.value = bases.items;
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = caught instanceof ConsoleApiError ? caught.message : 'Agent 详情加载失败';
  } finally {
    loading.value = false;
  }
}

async function saveDraft(): Promise<void> {
  if (!agent.value) return;
  error.value = '';
  notice.value = '';
  conflict.value = '';
  saving.value = true;
  try {
    const updated = await updateAgentDraft(agentId.value, {
      revision: agent.value.draft.revision,
      name: form.name,
      description: form.description,
      systemPrompt: form.systemPrompt,
      modelRef: form.modelRef,
      tools: [...form.tools],
      knowledgeBaseIds: [...form.knowledgeBaseIds],
      knowledgeTopK: form.knowledgeTopK,
      knowledgeMinScore: form.knowledgeMinScore,
      knowledgeMaxContextChars: form.knowledgeMaxContextChars,
    }, csrfToken.value);
    applyAgent(updated);
    notice.value = `草稿已保存（修订 ${updated.draft.revision}）`;
  } catch (caught) {
    if (handleAuthError(caught)) return;
    if (caught instanceof ConsoleApiError && caught.status === 409) {
      conflict.value = '草稿已在其他窗口被修改。请重新加载最新草稿后再保存；当前表单内容未被覆盖。';
    } else if (caught instanceof ConsoleApiError) {
      error.value = caught.message;
    } else {
      error.value = '保存草稿失败';
    }
  } finally {
    saving.value = false;
  }
}

function requestPublish(): void {
  confirmingPublish.value = true;
  pendingRestore.value = null;
  error.value = '';
}

async function confirmPublish(): Promise<void> {
  if (!agent.value) return;
  confirmingPublish.value = false;
  error.value = '';
  notice.value = '';
  conflict.value = '';
  publishing.value = true;
  try {
    const version = await publishAgent(agentId.value, agent.value.draft.revision, csrfToken.value);
    notice.value = `已发布不可变版本 v${version.version}`;
    await loadData(false);
  } catch (caught) {
    if (handleAuthError(caught)) return;
    if (caught instanceof ConsoleApiError && caught.status === 409) {
      conflict.value = '发布冲突：草稿已被修改或该修订已发布。请重新加载最新状态。';
    } else if (caught instanceof ConsoleApiError) {
      error.value = caught.message;
    } else {
      error.value = '发布失败';
    }
  } finally {
    publishing.value = false;
  }
}

function requestRestore(version: number): void {
  pendingRestore.value = version;
  confirmingPublish.value = false;
  error.value = '';
}

async function confirmRestore(): Promise<void> {
  if (!agent.value || pendingRestore.value === null) return;
  const version = pendingRestore.value;
  pendingRestore.value = null;
  error.value = '';
  notice.value = '';
  conflict.value = '';
  restoring.value = true;
  try {
    const updated = await restoreAgentVersion(
      agentId.value, version, agent.value.draft.revision, csrfToken.value);
    applyAgent(updated);
    activeTab.value = 'config';
    notice.value = `已将 v${version} 的内容复制到草稿（修订 ${updated.draft.revision}）。确认无误后请重新发布。`;
  } catch (caught) {
    if (handleAuthError(caught)) return;
    if (caught instanceof ConsoleApiError && caught.status === 409) {
      conflict.value = '恢复冲突：草稿已在其他窗口被修改。请重新加载最新状态。';
    } else if (caught instanceof ConsoleApiError) {
      error.value = caught.message;
    } else {
      error.value = '恢复版本失败';
    }
  } finally {
    restoring.value = false;
  }
}

function requestLifecycle(action: 'archive' | 'restore'): void {
  pendingLifecycle.value = action;
}

async function confirmLifecycle(): Promise<void> {
  const action = pendingLifecycle.value;
  if (!action || !session.admin) return;
  lifecycleBusy.value = true;
  error.value = '';
  notice.value = '';
  try {
    const updated = action === 'archive'
      ? await archiveAgent(agentId.value, session.admin.csrfToken)
      : await restoreAgent(agentId.value, session.admin.csrfToken);
    applyAgent(updated);
    notice.value = action === 'archive' ? 'Agent 已归档，新建 Run 将被拒绝' : 'Agent 已恢复为活跃';
    pendingLifecycle.value = null;
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = caught instanceof ConsoleApiError ? caught.message : 'Agent 生命周期操作失败';
  } finally {
    lifecycleBusy.value = false;
  }
}

function toggleTool(name: string, checked: boolean): void {
  if (checked) {
    if (!form.tools.includes(name)) form.tools = [...form.tools, name].sort();
  } else {
    form.tools = form.tools.filter((item) => item !== name);
  }
}

function removeTool(name: string): void {
  form.tools = form.tools.filter((item) => item !== name);
}

function toggleKnowledgeBase(kbId: string, checked: boolean): void {
  if (checked) {
    if (!form.knowledgeBaseIds.includes(kbId) && form.knowledgeBaseIds.length < 16) {
      form.knowledgeBaseIds = [...form.knowledgeBaseIds, kbId].sort();
    }
  } else {
    form.knowledgeBaseIds = form.knowledgeBaseIds.filter((item) => item !== kbId);
  }
}

function sourceLabel(source: string): string {
  if (source === 'mcp') return 'MCP';
  if (source === 'openapi') return 'OpenAPI';
  return 'HTTP';
}

onMounted(() => { void loadData(); });
</script>

<template>
  <div data-testid="agent-detail">
    <p v-if="loading && !agent" class="muted">正在加载 Agent…</p>
    <section v-else-if="error && !agent" class="panel">
      <p class="notice error" role="alert" data-testid="agent-load-error">{{ error }}</p>
      <button type="button" @click="loadData()">重试</button>
    </section>
    <template v-else-if="agent">
      <header class="page-heading">
        <div>
          <h1 data-testid="agent-title">
            {{ agent.draft.name }}
            <span class="mono muted title-id">{{ agent.agentId }}</span>
          </h1>
          <div class="chips">
            <span class="badge" data-testid="draft-revision">草稿修订 {{ agent.draft.revision }}</span>
            <span v-if="agent.published" class="badge ok" data-testid="published-badge">
              已发布 v{{ agent.published.version }}
            </span>
            <span v-else class="badge warn" data-testid="not-published-badge">尚未发布</span>
            <span
              class="badge"
              :class="agent.status === 'archived' ? 'danger' : 'ok'"
              data-testid="agent-status"
            >{{ agent.status === 'archived' ? '已归档' : '活跃' }}</span>
            <span v-if="agent.unpublishedChanges" class="badge warn" data-testid="unpublished-badge">
              草稿有未发布更改
            </span>
            <span v-if="conflict" class="badge danger" data-testid="conflict-badge">草稿冲突</span>
          </div>
        </div>
        <div class="actions">
          <router-link to="/agents" class="button-link" data-testid="back-to-agents">返回列表</router-link>
          <button type="button" data-testid="reload-agent" :disabled="loading" @click="loadData()">重新加载</button>
          <button
            v-if="canManageAgents"
            type="button"
            :data-testid="agent.status === 'archived' ? 'restore-agent' : 'archive-agent'"
            @click="requestLifecycle(agent.status === 'archived' ? 'restore' : 'archive')"
          >{{ agent.status === 'archived' ? '恢复 Agent' : '归档 Agent' }}</button>
        </div>
      </header>
      <p v-if="error" class="notice error" role="alert" data-testid="agent-error">{{ error }}</p>
      <p v-if="notice" class="notice ok" data-testid="agent-notice">{{ notice }}</p>
      <div
        v-if="pendingLifecycle"
        class="confirm-box"
        role="alert"
        data-testid="lifecycle-confirm-box"
      >
        <p v-if="pendingLifecycle === 'archive'">
          归档后该 Agent 禁止新建 Run，历史 Run、版本和审计仍保留。确认归档？
        </p>
        <p v-else>恢复后该 Agent 可重新接受新 Run。确认恢复？</p>
        <div class="actions">
          <button
            type="button"
            class="primary"
            :disabled="lifecycleBusy"
            data-testid="confirm-lifecycle"
            @click="confirmLifecycle"
          >{{ lifecycleBusy ? '提交中…' : '确认' }}</button>
          <button
            type="button"
            :disabled="lifecycleBusy"
            data-testid="cancel-lifecycle"
            @click="pendingLifecycle = null"
          >取消</button>
        </div>
      </div>
      <div v-if="conflict" class="notice warn" role="alert" data-testid="conflict-banner">
        {{ conflict }}
        <button type="button" class="link-button" data-testid="reload-conflict" @click="loadData(false)">重新加载最新草稿</button>
      </div>

      <div class="tabs" role="tablist" aria-label="Agent 配置分区">
        <button
          type="button"
          role="tab"
          :class="{ active: activeTab === 'config' }"
          :aria-selected="activeTab === 'config'"
          data-testid="tab-config"
          @click="selectTab('config')"
        >配置与发布</button>
        <button
          type="button"
          role="tab"
          :class="{ active: activeTab === 'versions' }"
          :aria-selected="activeTab === 'versions'"
          data-testid="tab-versions"
          @click="selectTab('versions')"
        >版本历史 <span class="tab-count">{{ versions.length }}</span></button>
        <button
          v-if="canManageAgents"
          type="button"
          role="tab"
          :class="{ active: activeTab === 'debug' }"
          :aria-selected="activeTab === 'debug'"
          data-testid="tab-debug"
          @click="selectTab('debug')"
        >调试</button>
      </div>

      <div v-if="activeTab === 'config'" class="two-column" data-testid="config-tab">
        <section class="panel">
          <div class="panel-head">
            <h3>草稿编辑</h3>
            <span class="muted small">{{ agent.draft.updatedAt }} · {{ agent.draft.updatedBy }}</span>
          </div>
          <form @submit.prevent="saveDraft">
            <label for="agent-name">名称</label>
            <input id="agent-name" v-model="form.name" type="text" data-testid="agent-name" />
            <label for="agent-description">描述</label>
            <input id="agent-description" v-model="form.description" type="text" data-testid="agent-description" />
            <label for="agent-model">模型引用</label>
            <select id="agent-model" v-model="form.modelRef" data-testid="agent-model">
              <option v-for="model in availableModels" :key="model" :value="model">{{ modelLabel(model) }}</option>
            </select>
            <span
              v-if="selectedModelDescription"
              class="muted small field-hint"
              data-testid="agent-model-description"
            >{{ selectedModelDescription }}</span>
            <label for="agent-prompt">系统提示词</label>
            <textarea id="agent-prompt" v-model="form.systemPrompt" data-testid="agent-prompt"></textarea>

            <label for="tool-search">只读工具绑定</label>
            <input
              id="tool-search"
              v-model="toolQuery"
              type="text"
              title="按工具名称搜索"
              data-testid="tool-search"
            />
            <p class="muted small">
              编辑器只允许绑定当前作用域已授权的只读工具；写工具不会出现在可勾选列表中，运行时还会与当前授权取交集。
            </p>
            <div class="chips" data-testid="selected-tools">
              <span v-if="form.tools.length === 0" class="muted small" data-testid="selected-tools-empty">未绑定工具（运行时无只读工具）</span>
              <span v-for="name in form.tools" :key="name" class="chip">
                <span class="mono">{{ name }}</span>
                <span v-if="unavailableBound.includes(name)" class="badge danger">当前不可用</span>
                <button type="button" class="link-button" :aria-label="`移除 ${name}`" @click="removeTool(name)">移除</button>
              </span>
            </div>
            <p v-if="unavailableBound.length > 0" class="notice warn" data-testid="unavailable-bound">
              已绑定但当前不可用的工具：{{ unavailableBound.join('、') }}。发布前请移除或恢复授权。
            </p>
            <div class="tool-list" data-testid="tool-list">
              <p v-if="filteredCatalog.length === 0" class="muted small" data-testid="tools-empty">没有匹配的连接器工具</p>
              <label
                v-for="item in filteredCatalog"
                :key="item.name"
                class="tool-item"
                :class="{ unavailable: !item.bindable }"
                :for="`tool-${item.name}`"
              >
                <span class="inline">
                  <input
                    :id="`tool-${item.name}`"
                    type="checkbox"
                    :checked="form.tools.includes(item.name)"
                    :disabled="!item.bindable"
                    :data-testid="`tool-checkbox-${item.name}`"
                    @change="toggleTool(item.name, ($event.target as HTMLInputElement).checked)"
                  />
                  <span class="mono">{{ item.name }}</span>
                </span>
                <span class="tool-meta">
                  {{ sourceLabel(item.source) }} · {{ item.readOnly ? '只读（可绑定）' : '写（不可绑定，走独立审批）' }}
                </span>
              </label>
            </div>

            <label>知识库绑定（只读检索）</label>
            <p class="muted small">仅可选择当前工作区的 ACTIVE 知识库；归档知识库不可新绑定，发布时会再次校验。</p>
            <div class="tool-list" data-testid="agent-knowledge-list">
              <p v-if="knowledgeBases.length === 0" class="muted small" data-testid="agent-knowledge-empty">暂无可用知识库</p>
              <label
                v-for="item in knowledgeBases"
                :key="item.kbId"
                class="tool-item"
              >
                <span class="inline">
                  <input
                    type="checkbox"
                    :checked="form.knowledgeBaseIds.includes(item.kbId)"
                    :disabled="item.status !== 'ACTIVE' && !form.knowledgeBaseIds.includes(item.kbId)"
                    :data-testid="`agent-knowledge-${item.kbId}`"
                    @change="toggleKnowledgeBase(item.kbId, ($event.target as HTMLInputElement).checked)"
                  />
                  <span>{{ item.name }}</span>
                </span>
                <span class="tool-meta">{{ item.status }} · {{ item.kbId }}</span>
              </label>
            </div>
            <div class="chips">
              <label>TopK <input v-model.number="form.knowledgeTopK" type="number" min="1" max="20" data-testid="agent-knowledge-topk" /></label>
              <label>最低分 <input v-model.number="form.knowledgeMinScore" type="number" min="0" max="1" step="0.05" data-testid="agent-knowledge-minscore" /></label>
              <label>上下文预算 <input v-model.number="form.knowledgeMaxContextChars" type="number" min="256" max="20000" data-testid="agent-knowledge-maxcontext" /></label>
            </div>

            <p v-if="dirty" class="muted small" data-testid="dirty-hint">有未保存的修改。</p>
            <div v-if="canManageAgents" class="actions">
              <button type="submit" class="primary" :disabled="saving || !dirty" data-testid="save-draft">
                {{ saving ? '保存中…' : '保存草稿' }}
              </button>
              <button
                v-if="canManageAgents"
                type="button"
                :disabled="!canPublish"
                data-testid="publish-button"
                @click="requestPublish"
              >发布</button>
              <span v-if="dirty" class="muted small">请先保存草稿再发布</span>
            </div>
          </form>
          <div v-if="confirmingPublish" class="confirm-box" data-testid="publish-confirm-box">
            <p>确认发布草稿修订 {{ agent.draft.revision }} 为新的不可变版本吗？</p>
            <div class="actions">
              <button type="button" class="primary" :disabled="publishing" data-testid="confirm-publish" @click="confirmPublish">
                {{ publishing ? '发布中…' : '确认发布' }}
              </button>
              <button type="button" :disabled="publishing" data-testid="cancel-publish" @click="confirmingPublish = false">取消</button>
            </div>
          </div>
        </section>

        <div>
          <section class="panel facts-panel" data-testid="published-panel">
            <h3>已发布版本</h3>
            <template v-if="agent.published">
              <div class="chips">
                <span class="badge ok">v{{ agent.published.version }}</span>
                <span class="badge">来源修订 {{ agent.published.sourceRevision }}</span>
                <span class="muted small">{{ agent.published.publishedAt }} · {{ agent.published.publishedBy }}</span>
              </div>
              <p><strong>名称：</strong>{{ agent.published.name }}</p>
              <p><strong>描述：</strong>{{ agent.published.description || '（无）' }}</p>
              <p><strong>模型引用：</strong><span class="mono">{{ agent.published.modelRef }}</span></p>
              <label>系统提示词（已发布）</label>
              <pre data-testid="published-prompt">{{ agent.published.systemPrompt }}</pre>
              <label>只读工具（已发布）</label>
              <div class="chips" data-testid="published-tools">
                <span v-if="agent.published.tools.length === 0" class="muted small">未绑定工具</span>
                <span v-for="name in agent.published.tools" :key="name" class="chip mono">{{ name }}</span>
              </div>
            </template>
            <p v-else class="notice warn" data-testid="not-published">尚未发布，调试入口不可用。</p>
          </section>

        </div>
      </div>

      <section v-else-if="activeTab === 'versions'" class="panel" data-testid="versions-tab">
        <div class="panel-head">
          <h2>版本历史</h2>
          <span class="muted small">{{ versions.length }} 个版本</span>
        </div>
        <p v-if="versions.length === 0" class="empty-state" data-testid="versions-empty">还没有已发布版本</p>
        <div v-else data-testid="versions-list">
          <div v-for="version in versions" :key="version.version" class="version-card">
            <div class="panel-head">
              <div class="chips">
                <span class="badge ok">v{{ version.version }}</span>
                <span class="badge">修订 {{ version.sourceRevision }}</span>
                <span v-if="agent.publishedVersion === version.version" class="badge">当前发布</span>
              </div>
              <button
                v-if="canManageAgents"
                type="button"
                :disabled="restoring || version.version === pendingRestore"
          :data-testid="`restore-${version.version}`"
                @click="requestRestore(version.version)"
              >恢复为草稿</button>
            </div>
            <p class="small"><strong>{{ version.name }}</strong> · {{ version.publishedAt }} · {{ version.publishedBy }}</p>
            <p class="muted small" :data-testid="`version-model-${version.version}`">
              模型引用：<span class="mono">{{ version.modelRef }}</span>
            </p>
            <p class="muted small">工具：{{ version.tools.length === 0 ? '未绑定' : version.tools.join('、') }}</p>
            <div v-if="pendingRestore === version.version" class="confirm-box" data-testid="restore-confirm-box">
              <p>将 v{{ version.version }} 复制到草稿（会覆盖当前草稿内容，不改变已发布版本）。之后需要重新发布才会生效。</p>
              <div class="actions">
                <button type="button" class="primary" :disabled="restoring" data-testid="confirm-restore" @click="confirmRestore">
                  {{ restoring ? '恢复中…' : '确认复制到草稿' }}
                </button>
                <button type="button" :disabled="restoring" data-testid="cancel-restore" @click="pendingRestore = null">取消</button>
              </div>
            </div>
          </div>
        </div>
      </section>

      <div v-if="debugMounted" v-show="activeTab === 'debug'" data-testid="debug-tab">
        <DebugPanel
          :agent="agent"
          :csrf-token="csrfToken"
        />
      </div>
    </template>
  </div>
</template>
