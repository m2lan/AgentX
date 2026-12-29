<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { issueApproverToken } from '../api/console';
import { ConsoleApiError } from '../api/http';
import {
  AgentXEmbedClient,
  AgentXEmbedError,
  type ToolApprovalView,
} from '../lib/embed';
import { session } from '../stores/session';

const TOKEN_REFRESH_SKEW_MS = 30_000;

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
    if (caught instanceof ConsoleApiError && caught.status === 401) {
      session.approver = null;
      await router.push('/approvals/login');
      return;
    }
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
    if (caught instanceof ConsoleApiError && caught.status === 401) {
      session.approver = null;
      await router.push('/approvals/login');
      return;
    }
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

onMounted(() => { void load(true); });
</script>

<template>
  <div data-testid="approvals-page">
    <header class="page-heading">
      <div>
        <h1>待审批队列</h1>
        <p class="subtitle">
          审批身份：{{ session.approver?.username }}
          <span class="scope-sep">·</span>
          作用域
          <span class="mono">{{ session.approver?.tenantId }}/{{ session.approver?.workspaceId }}/{{ session.approver?.agentId }}</span>
          。平台管理员不会自动获得这里的权限。
        </p>
      </div>
      <div class="actions">
        <button type="button" :disabled="loading" data-testid="approvals-refresh" @click="load(true)">刷新待办</button>
      </div>
    </header>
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
  </div>
</template>
