<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import {
  issueApproverToken,
  listWriteExecutions,
  resolveWriteExecution,
} from '../api/console';
import { ConsoleApiError } from '../api/http';
import type { WriteExecution } from '../api/types';
import {
  AgentXEmbedClient,
  AgentXEmbedError,
  type ToolApprovalView,
} from '../lib/embed';
import { session } from '../stores/session';

const TOKEN_REFRESH_SKEW_MS = 30_000;
const EXECUTION_STATUSES = [
  ['', '全部状态'],
  ['unknown_outcome', '结果未知（待核对）'],
  ['pending_execution', '待执行'],
  ['executing', '执行中'],
  ['succeeded', '执行成功'],
  ['failed', '执行失败'],
  ['resolved_succeeded', '已核销：成功'],
  ['resolved_failed', '已核销：失败'],
] as const;

const router = useRouter();
const client = ref<AgentXEmbedClient | null>(null);
const items = ref<ToolApprovalView[]>([]);
const nextCursor = ref<string | null>(null);
const loading = ref(true);
const loadingMore = ref(false);
const error = ref('');
const notice = ref('');
const busyId = ref<string | null>(null);
const reasons = reactive<Record<string, string>>({});
let clientExpiresAt: number | null = null;
let lazyClient: Promise<AgentXEmbedClient> | null = null;

const activeTab = ref<'pending' | 'executions'>('pending');
const executions = ref<WriteExecution[]>([]);
const executionCursor = ref<string | null>(null);
const executionLoading = ref(false);
const executionLoadingMore = ref(false);
const executionError = ref('');
const executionNotice = ref('');
const executionFilters = reactive({ status: '', toolName: '' });
const resolving = ref<WriteExecution | null>(null);
const resolutionOutcome = ref<'succeeded' | 'failed'>('succeeded');
const resolutionNote = ref('');
const resolutionBusy = ref(false);

function describeError(caught: unknown): string {
  if (caught instanceof AgentXEmbedError) {
    return `${caught.message}${caught.status ? `（HTTP ${caught.status}）` : ''}`;
  }
  if (caught instanceof ConsoleApiError) {
    return caught.status === 401
      ? '审批会话已过期，请重新登录'
      : caught.message;
  }
  if (caught instanceof DOMException && caught.name === 'AbortError') return '请求已取消';
  return '审批请求失败';
}

function isClientFresh(): boolean {
  if (!client.value) return false;
  if (clientExpiresAt === null || Number.isNaN(clientExpiresAt)) return true;
  return Date.now() < clientExpiresAt - TOKEN_REFRESH_SKEW_MS;
}

async function ensureClient(forceRefresh = false): Promise<AgentXEmbedClient> {
  if (!forceRefresh && isClientFresh()) {
    return client.value!;
  }
  if (forceRefresh) {
    client.value = null;
    clientExpiresAt = null;
    lazyClient = null;
  }
  if (!lazyClient) {
    lazyClient = (async () => {
      if (!session.approver) {
        await router.push('/approvals/login');
        throw new ConsoleApiError(401, 'unauthenticated', '审批会话已过期，请重新登录');
      }
      const issued = await issueApproverToken(session.approver.csrfToken);
      const parsedExpiry = Date.parse(issued.expiresAt);
      clientExpiresAt = Number.isFinite(parsedExpiry) ? parsedExpiry : null;
      const created = new AgentXEmbedClient({
        baseUrl: window.location.origin,
        token: issued.token,
      });
      client.value = created;
      return created;
    })().finally(() => { lazyClient = null; });
  }
  return lazyClient;
}

async function withFreshClient<T>(
  operation: (active: AgentXEmbedClient) => Promise<T>,
): Promise<T> {
  const active = await ensureClient(false);
  try {
    return await operation(active);
  } catch (caught) {
    if (caught instanceof AgentXEmbedError && caught.status === 401) {
      const refreshed = await ensureClient(true);
      return operation(refreshed);
    }
    throw caught;
  }
}

async function handleSessionExpiry(caught: unknown): Promise<boolean> {
  if (caught instanceof ConsoleApiError && caught.status === 401) {
    session.approver = null;
    await router.push('/approvals/login');
    return true;
  }
  if (caught instanceof AgentXEmbedError && caught.status === 401) {
    session.approver = null;
    await router.push('/approvals/login');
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
    const page = await withFreshClient((active) => active.listPendingApprovals({
      limit: 50,
      cursor: reset ? undefined : nextCursor.value ?? undefined,
    }));
    items.value = reset ? page.items : [...items.value, ...page.items];
    nextCursor.value = page.nextCursor;
    for (const item of items.value) {
      if (reasons[item.approvalId] === undefined) reasons[item.approvalId] = '';
    }
  } catch (caught) {
    if (await handleSessionExpiry(caught)) return;
    error.value = describeError(caught);
  } finally {
    loading.value = false;
    loadingMore.value = false;
  }
}

async function decide(item: ToolApprovalView, approval: boolean): Promise<void> {
  error.value = '';
  notice.value = '';
  busyId.value = item.approvalId;
  try {
    const reason = (reasons[item.approvalId] ?? '').trim();
    const options = reason ? { reason } : {};
    const result = await withFreshClient((active) => approval
      ? active.approve(item.runId, item.approvalId, options)
      : active.reject(item.runId, item.approvalId, options));
    notice.value = approval
      ? `已批准 ${result.toolName}（${result.approvalId}），当前票数 ${result.approvalsReceived}/${result.requiredApprovals}，状态 ${result.status}`
      : `已拒绝 ${result.toolName}（${result.approvalId}），状态 ${result.status}`;
    await load(true);
  } catch (caught) {
    if (await handleSessionExpiry(caught)) return;
    const message = describeError(caught);
    // Conflicts are resolved by refreshing the queue from the server.
    try {
      await load(true);
    } catch {
      // Preserve the original decision error above.
    }
    error.value = message;
  } finally {
    busyId.value = null;
  }
}

function formatArguments(argumentsJson: Record<string, unknown>): string {
  try {
    return JSON.stringify(argumentsJson, null, 2);
  } catch {
    return '（无法显示参数）';
  }
}

function switchTab(tab: 'pending' | 'executions'): void {
  activeTab.value = tab;
  if (tab === 'executions') {
    void loadExecutions(true);
  }
}

async function loadExecutions(reset = true): Promise<void> {
  if (reset) {
    executionLoading.value = true;
    executionError.value = '';
  } else {
    executionLoadingMore.value = true;
  }
  try {
    const page = await listWriteExecutions({
      status: executionFilters.status || undefined,
      toolName: executionFilters.toolName.trim() || undefined,
      limit: 50,
      cursor: reset ? undefined : executionCursor.value ?? undefined,
    });
    executions.value = reset ? page.items : [...executions.value, ...page.items];
    executionCursor.value = page.nextCursor;
  } catch (caught) {
    if (await handleSessionExpiry(caught)) return;
    executionError.value = describeError(caught);
  } finally {
    executionLoading.value = false;
    executionLoadingMore.value = false;
  }
}

function openResolution(item: WriteExecution): void {
  if (item.status !== 'unknown_outcome') return;
  executionError.value = '';
  executionNotice.value = '';
  resolving.value = item;
  resolutionOutcome.value = 'succeeded';
  resolutionNote.value = '';
}

function closeResolution(): void {
  if (resolutionBusy.value) return;
  resolving.value = null;
}

async function submitResolution(): Promise<void> {
  const target = resolving.value;
  if (!target || !session.approver) return;
  const note = resolutionNote.value.trim();
  if (!note) {
    executionError.value = '请填写非空核销说明';
    return;
  }
  executionError.value = '';
  executionNotice.value = '';
  resolutionBusy.value = true;
  try {
    const updated = await resolveWriteExecution(
      target.executionId,
      resolutionOutcome.value,
      note,
      session.approver.csrfToken,
    );
    executionNotice.value = `已记录核销结论：${updated.status === 'resolved_succeeded' ? '成功' : '失败'}（${updated.executionId}）`;
    resolving.value = null;
    await loadExecutions(true);
  } catch (caught) {
    if (await handleSessionExpiry(caught)) return;
    const message = describeError(caught);
    if (caught instanceof ConsoleApiError && caught.status === 409) {
      resolving.value = null;
      await loadExecutions(true);
    }
    executionError.value = message;
  } finally {
    resolutionBusy.value = false;
  }
}

onMounted(() => { void load(true); });
</script>

<template>
  <div data-testid="approvals-page">
    <header class="page-heading">
      <div>
        <h1>审批与执行核对</h1>
        <p class="subtitle">
          审批身份：{{ session.approver?.username }}
          <span class="scope-sep">·</span>
          作用域
          <span class="mono">{{ session.approver?.tenantId }}/{{ session.approver?.workspaceId }}/{{ session.approver?.agentId }}</span>
          。平台管理员不会自动获得这里的权限。
        </p>
      </div>
      <div class="actions">
        <button
          v-if="activeTab === 'pending'"
          type="button"
          :disabled="loading"
          data-testid="approvals-refresh"
          @click="load(true)"
        >刷新待办</button>
        <button
          v-else
          type="button"
          :disabled="executionLoading"
          data-testid="executions-refresh"
          @click="loadExecutions(true)"
        >刷新台账</button>
      </div>
    </header>

    <div class="approval-tabs" role="tablist" data-testid="approvals-tabs">
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'pending'"
        :class="{ 'tab-active': activeTab === 'pending' }"
        data-testid="tab-pending"
        @click="switchTab('pending')"
      >待审批</button>
      <button
        type="button"
        role="tab"
        :aria-selected="activeTab === 'executions'"
        :class="{ 'tab-active': activeTab === 'executions' }"
        data-testid="tab-executions"
        @click="switchTab('executions')"
      >执行台账与异常核对</button>
    </div>

    <template v-if="activeTab === 'pending'">
      <p v-if="error" class="notice error" role="alert" data-testid="approval-error">{{ error }}</p>
      <p v-if="notice" class="notice ok" data-testid="approval-notice">{{ notice }}</p>
      <div v-if="loading" class="panel empty-state" data-testid="approvals-loading">正在加载待办…</div>
      <div v-else-if="items.length === 0" class="panel empty-state" data-testid="approvals-empty">
        当前没有需要你决定的待审批请求。
      </div>
      <div v-else data-testid="approvals-list" class="panel approval-list">
        <article
          v-for="item in items"
          :key="item.approvalId"
          class="approval-card"
          :data-testid="`approval-item-${item.approvalId}`"
        >
          <div class="panel-head">
            <div>
              <h2 class="mono">{{ item.toolName }} <span class="badge warn">{{ item.status }}</span></h2>
              <p class="muted small">
                Run <span class="mono">{{ item.runId }}</span> · Approval <span class="mono">{{ item.approvalId }}</span>
                · 创建于 {{ item.createdAt }}
              </p>
            </div>
            <span class="badge" :data-testid="`approval-votes-${item.approvalId}`">
              票数 {{ item.approvalsReceived }}/{{ item.requiredApprovals }}
            </span>
          </div>
          <label>授权详情（非 HTML 原样展示）</label>
          <pre :data-testid="`approval-arguments-${item.approvalId}`">{{ formatArguments(item.arguments) }}</pre>
          <p v-if="item.decisionReason" class="muted small">已记录理由：{{ item.decisionReason }}</p>
          <label :for="`reason-${item.approvalId}`">决定理由（可选，最多 500 字符）</label>
          <input
            :id="`reason-${item.approvalId}`"
            v-model="reasons[item.approvalId]"
            type="text"
            maxlength="500"
            :disabled="busyId === item.approvalId"
            :data-testid="`approval-reason-${item.approvalId}`"
            title="可选的审批理由"
          />
          <div class="actions">
            <button
              type="button"
              class="primary"
              :disabled="busyId === item.approvalId"
              :data-testid="`approval-approve-${item.approvalId}`"
              @click="decide(item, true)"
            >批准</button>
            <button
              type="button"
              class="danger"
              :disabled="busyId === item.approvalId"
              :data-testid="`approval-reject-${item.approvalId}`"
              @click="decide(item, false)"
            >拒绝</button>
          </div>
        </article>
        <div v-if="nextCursor" class="actions">
          <button type="button" :disabled="loadingMore" data-testid="approvals-load-more" @click="load(false)">
            {{ loadingMore ? '加载中…' : '加载更多' }}
          </button>
        </div>
      </div>
    </template>

    <template v-else>
      <div class="panel filter-panel">
        <div class="execution-filters">
          <div>
            <label for="execution-status-filter">执行状态</label>
            <select
              id="execution-status-filter"
              v-model="executionFilters.status"
              data-testid="execution-status-filter"
            >
              <option v-for="[value, label] in EXECUTION_STATUSES" :key="value" :value="value">
                {{ label }}
              </option>
            </select>
          </div>
          <div>
            <label for="execution-tool-filter">工具名称</label>
            <input
              id="execution-tool-filter"
              v-model="executionFilters.toolName"
              type="text"
              maxlength="128"
              placeholder="按工具名精确筛选"
              data-testid="execution-tool-filter"
              @keyup.enter="loadExecutions(true)"
            />
          </div>
          <div class="actions filter-actions">
            <button
              type="button"
              class="primary"
              :disabled="executionLoading"
              data-testid="execution-filter-apply"
              @click="loadExecutions(true)"
            >应用筛选</button>
          </div>
        </div>
        <p class="muted small">
          台账只展示脱敏摘要，不包含写工具参数、请求头或上游响应正文。结果未知的记录只能由审批人核销，核销不会再次调用写工具。
        </p>
      </div>

      <p v-if="executionError" class="notice error" role="alert" data-testid="execution-error">{{ executionError }}</p>
      <p v-if="executionNotice" class="notice ok" data-testid="execution-notice">{{ executionNotice }}</p>
      <div v-if="executionLoading" class="panel empty-state" data-testid="executions-loading">正在加载执行台账…</div>
      <div v-else-if="executions.length === 0" class="panel empty-state" data-testid="executions-empty">
        当前筛选条件下没有执行台账记录。
      </div>
      <div v-else class="panel execution-list" data-testid="executions-list">
        <article
          v-for="item in executions"
          :key="item.executionId"
          class="execution-card"
          :data-testid="`execution-item-${item.executionId}`"
        >
          <div class="panel-head">
            <div>
              <h2 class="mono">
                {{ item.toolName }}
                <span class="badge" :class="item.status === 'unknown_outcome' ? 'warn' : ''">{{ item.status }}</span>
              </h2>
              <p class="muted small">
                Execution <span class="mono">{{ item.executionId }}</span>
                · Approval <span class="mono">{{ item.approvalId }}</span>
              </p>
            </div>
            <span class="badge" :data-testid="`execution-attempts-${item.executionId}`">
              尝试 {{ item.attemptCount }} 次
            </span>
          </div>
          <dl class="execution-meta">
            <div>
              <dt>Run</dt>
              <dd class="mono">{{ item.runId }}</dd>
            </div>
            <div>
              <dt>幂等键</dt>
              <dd class="mono" :data-testid="`execution-idempotency-${item.executionId}`">{{ item.idempotencyKey }}</dd>
            </div>
            <div>
              <dt>失败分类</dt>
              <dd class="mono">{{ item.failureClass ?? '—' }}</dd>
            </div>
            <div>
              <dt>创建时间</dt>
              <dd>{{ item.createdAt }}</dd>
            </div>
            <div>
              <dt>完成时间</dt>
              <dd>{{ item.finishedAt ?? '—' }}</dd>
            </div>
            <div v-if="item.receiptDigest">
              <dt>回执摘要（SHA-256）</dt>
              <dd class="mono digest" :data-testid="`execution-digest-${item.executionId}`">{{ item.receiptDigest }}</dd>
            </div>
          </dl>
          <div v-if="item.resolvedAt" class="resolution-note" :data-testid="`execution-resolution-${item.executionId}`">
            <p class="muted small">
              核销人 <span class="mono">{{ item.resolvedBy }}</span>
              · 核销时间 {{ item.resolvedAt }}
            </p>
            <p>核销说明：{{ item.resolutionNote }}</p>
          </div>
          <div v-if="item.status === 'unknown_outcome'" class="actions">
            <button
              type="button"
              class="primary"
              :data-testid="`execution-resolve-${item.executionId}`"
              @click="openResolution(item)"
            >核对并核销</button>
          </div>
        </article>
        <div v-if="executionCursor" class="actions">
          <button
            type="button"
            :disabled="executionLoadingMore"
            data-testid="executions-load-more"
            @click="loadExecutions(false)"
          >{{ executionLoadingMore ? '加载中…' : '加载更多' }}</button>
        </div>
      </div>
    </template>

    <div
      v-if="resolving"
      class="modal-backdrop"
      role="presentation"
      data-testid="execution-resolve-dialog"
    >
      <section class="panel resolution-dialog" role="dialog" aria-modal="true" aria-labelledby="resolution-title">
        <h2 id="resolution-title">人工核对核销</h2>
        <p class="muted small">
          核销只更新执行台账的结论与留痕，绝对不会再次调用写工具。请先与上游业务系统核对实际结果。
        </p>
        <p class="mono small">
          {{ resolving.toolName }} · {{ resolving.executionId }}
        </p>
        <label for="execution-resolution-outcome">核销结论</label>
        <select
          id="execution-resolution-outcome"
          v-model="resolutionOutcome"
          :disabled="resolutionBusy"
          data-testid="execution-resolve-outcome"
        >
          <option value="succeeded">成功（上游已完成）</option>
          <option value="failed">失败（上游未完成）</option>
        </select>
        <label for="execution-resolution-note">核销说明（必填，最多 500 字符）</label>
        <textarea
          id="execution-resolution-note"
          v-model="resolutionNote"
          maxlength="500"
          :disabled="resolutionBusy"
          data-testid="execution-resolve-note"
          placeholder="例如：已核对上游工单 #123，写入成功"
        ></textarea>
        <div class="actions">
          <button
            type="button"
            class="primary"
            :disabled="resolutionBusy"
            data-testid="execution-resolve-submit"
            @click="submitResolution"
          >{{ resolutionBusy ? '提交中…' : '提交核销' }}</button>
          <button
            type="button"
            :disabled="resolutionBusy"
            data-testid="execution-resolve-cancel"
            @click="closeResolution"
          >取消</button>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.approval-tabs {
  display: flex;
  gap: 4px;
  margin: 0 0 16px;
  border-bottom: 1px solid var(--line);
}

.approval-tabs button {
  height: 36px;
  margin-bottom: -1px;
  border: 0;
  border-bottom: 2px solid transparent;
  border-radius: 0;
  background: transparent;
  color: var(--ink-2);
}

.approval-tabs button:hover:not(:disabled) {
  color: var(--primary);
  border-bottom-color: transparent;
}

.approval-tabs button.tab-active {
  color: var(--primary);
  border-bottom-color: var(--primary);
  font-weight: 500;
}

.execution-filters {
  display: grid;
  grid-template-columns: minmax(180px, 260px) minmax(220px, 1fr) auto;
  gap: 12px;
  align-items: end;
}

.filter-actions {
  padding-bottom: 1px;
}

.execution-meta {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 8px 20px;
  margin: 12px 0;
}

.execution-meta dt {
  color: var(--muted);
  font-size: 12px;
}

.execution-meta dd {
  margin: 2px 0 0;
  overflow-wrap: anywhere;
}

.digest {
  font-size: 12px;
}

.resolution-note {
  padding: 8px 12px;
  border-left: 3px solid var(--warn);
  background: var(--warn-soft);
  margin: 12px 0;
}

.modal-backdrop {
  position: fixed;
  inset: 0;
  z-index: 100;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background: rgba(15, 23, 42, 0.45);
}

.resolution-dialog {
  width: min(560px, 100%);
  max-height: calc(100vh - 48px);
  overflow: auto;
  padding: 20px;
}

@media (max-width: 760px) {
  .execution-filters {
    grid-template-columns: 1fr;
  }
}
</style>
