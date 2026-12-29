<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import {
  getConnectorPolicy,
  publishConnectorPolicy,
  rollbackConnectorPolicy,
  saveConnectorPolicyDraft,
  simulateConnectorPolicy,
} from '../api/console';
import { ConsoleApiError } from '../api/http';
import type {
  ConnectorPolicy,
  ConnectorPolicyRule,
  ConnectorPolicyView,
} from '../api/types';
import { session } from '../stores/session';

const router = useRouter();
const view = ref<ConnectorPolicyView | null>(null);
const revision = ref(0);
const defaultEffect = ref<'allow' | 'deny'>('allow');
const rulesText = ref('[]');
const loading = ref(true);
const saving = ref(false);
const publishing = ref(false);
const rollingBack = ref(false);
const error = ref('');
const notice = ref('');
const rollbackTarget = ref<number | null>(null);
const simulation = reactive({
  source: 'draft' as 'draft' | string,
  toolName: 'orders_read',
  access: 'read' as 'read' | 'write',
  agentId: 'agent-a',
  externalUserId: 'alice',
  roles: 'analyst',
  result: null as boolean | null,
});
const canManagePolicy = computed(() => {
  const roles = session.admin?.roles;
  return roles === undefined || roles.includes('platform_admin');
});

function apply(next: ConnectorPolicyView): void {
  view.value = next;
  revision.value = next.state?.revision ?? 0;
  defaultEffect.value = next.state?.draft.defaultEffect ?? 'allow';
  rulesText.value = JSON.stringify(next.state?.draft.rules ?? [], null, 2);
}

function handleAuthError(caught: unknown): boolean {
  if (caught instanceof ConsoleApiError && caught.status === 401) {
    session.admin = null;
    void router.push('/login');
    return true;
  }
  return false;
}

async function load(): Promise<void> {
  loading.value = true;
  error.value = '';
  try {
    apply(await getConnectorPolicy());
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = caught instanceof ConsoleApiError ? caught.message : '访问策略加载失败';
  } finally {
    loading.value = false;
  }
}

function draftPolicy(): ConnectorPolicy {
  let parsed: unknown;
  try {
    parsed = JSON.parse(rulesText.value);
  } catch {
    throw new Error('规则必须是合法 JSON 数组');
  }
  if (!Array.isArray(parsed)) {
    throw new Error('规则必须是 JSON 数组');
  }
  return {
    defaultEffect: defaultEffect.value,
    rules: parsed as ConnectorPolicyRule[],
  };
}

async function saveDraft(): Promise<void> {
  if (!session.admin || !canManagePolicy.value) return;
  saving.value = true;
  error.value = '';
  notice.value = '';
  try {
    const next = await saveConnectorPolicyDraft(
      revision.value, draftPolicy(), session.admin.csrfToken);
    apply(next);
    notice.value = `草稿已保存（修订 ${next.state?.revision ?? revision.value}）`;
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = caught instanceof Error ? caught.message : '草稿保存失败';
  } finally {
    saving.value = false;
  }
}

async function publish(): Promise<void> {
  if (!session.admin || !canManagePolicy.value) return;
  publishing.value = true;
  error.value = '';
  notice.value = '';
  try {
    const next = await publishConnectorPolicy(revision.value, session.admin.csrfToken);
    apply(next);
    notice.value = `已发布不可变策略版本 v${next.published?.version ?? '?'}`;
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = caught instanceof ConsoleApiError ? caught.message : '策略发布失败';
    await load();
  } finally {
    publishing.value = false;
  }
}

async function confirmRollback(): Promise<void> {
  if (!session.admin || rollbackTarget.value === null || view.value?.state?.publishedVersion == null) {
    return;
  }
  rollingBack.value = true;
  error.value = '';
  notice.value = '';
  const target = rollbackTarget.value;
  try {
    const next = await rollbackConnectorPolicy(
      target,
      view.value.state.publishedVersion,
      session.admin.csrfToken,
    );
    apply(next);
    rollbackTarget.value = null;
    notice.value = `已回滚：v${target} 内容作为新版本 v${next.published?.version ?? '?'} 生效`;
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = caught instanceof ConsoleApiError ? caught.message : '策略回滚失败';
    await load();
  } finally {
    rollingBack.value = false;
  }
}

async function simulate(): Promise<void> {
  error.value = '';
  simulation.result = null;
  try {
    const payload = {
      toolName: simulation.toolName.trim(),
      access: simulation.access,
      agentId: simulation.agentId.trim(),
      externalUserId: simulation.externalUserId.trim(),
      roles: simulation.roles.split(',').map((item) => item.trim()).filter(Boolean),
    };
    if (simulation.source === 'draft') {
      const result = await simulateConnectorPolicy({
        ...payload,
        candidate: draftPolicy(),
      });
      simulation.result = result.allowed;
    } else {
      const result = await simulateConnectorPolicy({
        ...payload,
        version: Number(simulation.source),
      });
      simulation.result = result.allowed;
    }
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = caught instanceof Error ? caught.message : '策略模拟失败';
  }
}

onMounted(() => { void load(); });
</script>

<template>
  <div data-testid="access-policy-page">
    <header class="page-heading">
      <div>
        <h1>连接器访问策略</h1>
        <p class="subtitle">
          静态配置与已发布版本只收窄、不放宽，deny 优先。写操作仅平台管理员可用；模拟不会执行工具。
        </p>
      </div>
      <div class="actions">
        <button type="button" :disabled="loading" data-testid="policy-refresh" @click="load">刷新</button>
      </div>
    </header>
    <p v-if="error" class="notice error" role="alert" data-testid="policy-error">{{ error }}</p>
    <p v-if="notice" class="notice ok" data-testid="policy-notice">{{ notice }}</p>
    <div v-if="loading" class="panel empty-state" data-testid="policy-loading">正在加载访问策略…</div>
    <template v-else>
      <section class="panel">
        <div class="panel-head">
          <h2>草稿</h2>
          <span class="muted small">
            修订 {{ revision }} · 最新发布版本 {{ view?.published?.version ?? '—' }}
          </span>
        </div>
        <label for="policy-default">默认效果</label>
        <select id="policy-default" v-model="defaultEffect" :disabled="!canManagePolicy" data-testid="policy-default-effect">
          <option value="allow">allow（仍受连接器/静态策略限制）</option>
          <option value="deny">deny（默认拒绝）</option>
        </select>
        <label for="policy-rules">规则（JSON 数组）</label>
        <textarea
          id="policy-rules"
          v-model="rulesText"
          class="policy-json"
          :disabled="!canManagePolicy"
          data-testid="policy-rules"
          spellcheck="false"
        ></textarea>
        <p class="muted small">
          每条规则字段：tool、access(any/read/write)、effect(allow/deny)、tenants/workspaces/agents/users/roles。
          模拟与发布前不会执行任何工具。
        </p>
        <div v-if="canManagePolicy" class="actions">
          <button type="button" class="primary" :disabled="saving" data-testid="policy-save" @click="saveDraft">
            {{ saving ? '保存中…' : '保存草稿' }}
          </button>
          <button type="button" :disabled="publishing || view?.state == null" data-testid="policy-publish" @click="publish">
            {{ publishing ? '发布中…' : '发布不可变版本' }}
          </button>
        </div>
      </section>

      <section class="panel">
        <div class="panel-head"><h2>策略模拟（只读）</h2></div>
        <div class="policy-sim-grid">
          <div>
            <label for="policy-sim-source">模拟来源</label>
            <select id="policy-sim-source" v-model="simulation.source" data-testid="policy-sim-source">
              <option value="draft">当前草稿</option>
              <option v-for="version in view?.versions ?? []" :key="version.version" :value="String(version.version)">
                版本 v{{ version.version }}
              </option>
            </select>
          </div>
          <div>
            <label for="policy-sim-tool">工具</label>
            <input id="policy-sim-tool" v-model="simulation.toolName" data-testid="policy-sim-tool" />
          </div>
          <div>
            <label for="policy-sim-access">访问类型</label>
            <select id="policy-sim-access" v-model="simulation.access" data-testid="policy-sim-access">
              <option value="read">read</option>
              <option value="write">write</option>
            </select>
          </div>
          <div>
            <label for="policy-sim-agent">Agent</label>
            <input id="policy-sim-agent" v-model="simulation.agentId" data-testid="policy-sim-agent" />
          </div>
          <div>
            <label for="policy-sim-user">用户</label>
            <input id="policy-sim-user" v-model="simulation.externalUserId" data-testid="policy-sim-user" />
          </div>
          <div>
            <label for="policy-sim-roles">角色（逗号分隔）</label>
            <input id="policy-sim-roles" v-model="simulation.roles" data-testid="policy-sim-roles" />
          </div>
        </div>
        <div class="actions">
          <button type="button" data-testid="policy-simulate" @click="simulate">执行只读模拟</button>
          <span v-if="simulation.result !== null" class="badge" :class="simulation.result ? 'ok' : 'danger'" data-testid="policy-sim-result">
            {{ simulation.result ? '允许' : '拒绝' }}
          </span>
        </div>
      </section>

      <section class="panel">
        <div class="panel-head">
          <h2>不可变版本历史</h2>
          <span class="muted small">{{ view?.versions.length ?? 0 }} 个版本</span>
        </div>
        <div v-if="(view?.versions.length ?? 0) === 0" class="empty-state" data-testid="policy-versions-empty">
          还没有已发布版本。
        </div>
        <div v-else data-testid="policy-versions">
          <article v-for="version in view?.versions ?? []" :key="version.version" class="policy-version" :data-testid="`policy-version-${version.version}`">
            <div class="panel-head">
              <div>
                <strong>v{{ version.version }}</strong>
                <span class="muted small"> 源修订 {{ version.sourceRevision }} · {{ version.publishedAt }} · {{ version.publishedBy }}</span>
              </div>
              <span v-if="view?.published?.version === version.version" class="badge ok">当前生效</span>
              <button
                v-else-if="canManagePolicy"
                type="button"
                :disabled="rollingBack"
                :data-testid="`policy-rollback-${version.version}`"
                @click="rollbackTarget = version.version"
              >回滚到此版本</button>
            </div>
            <p class="muted small">默认 {{ version.policy.defaultEffect }} · {{ version.policy.rules.length }} 条规则</p>
            <pre>{{ JSON.stringify(version.policy.rules, null, 2) }}</pre>
            <div v-if="rollbackTarget === version.version" class="confirm-box" data-testid="policy-rollback-confirm">
              <p>将 v{{ version.version }} 的内容发布为一个新的不可变版本并立即生效。确认回滚？</p>
              <div class="actions">
                <button type="button" class="primary" :disabled="rollingBack" data-testid="policy-rollback-confirm-button" @click="confirmRollback">
                  {{ rollingBack ? '回滚中…' : '确认回滚' }}
                </button>
                <button type="button" :disabled="rollingBack" @click="rollbackTarget = null">取消</button>
              </div>
            </div>
          </article>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.policy-json {
  min-height: 220px;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 12px;
}

.policy-sim-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
  gap: 10px 16px;
}

.policy-version {
  padding: 12px 0;
  border-top: 1px solid var(--line);
}

.policy-version pre {
  margin: 8px 0 0;
  max-height: 220px;
  overflow: auto;
  font-size: 12px;
}
</style>
