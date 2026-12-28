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

async function ensureClient(): Promise<AgentXEmbedClient> {
  if (client.value) return client.value;
  if (!session.approver) {
    await router.push('/approvals/login');
    throw new Error('No approver session');
  }
  const issued = await issueApproverToken(session.approver.csrfToken);
  const created = new AgentXEmbedClient({
    baseUrl: window.location.origin,
    token: issued.token,
  });
  client.value = created;
  return created;
}

async function load(reset = true): Promise<void> {
  if (reset) {
    loading.value = true;
    error.value = '';
  } else {
    loadingMore.value = true;
  }
  try {
    const active = await ensureClient();
    const page = await active.listPendingApprovals({
      limit: 50,
      cursor: reset ? undefined : nextCursor.value ?? undefined,
    });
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
    const active = await ensureClient();
    const reason = (reasons[item.approvalId] ?? '').trim();
    const options = reason ? { reason } : {};
    const result = approval
      ? await active.approve(item.runId, item.approvalId, options)
      : await active.reject(item.runId, item.approvalId, options);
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
    <section class="panel">
      <div class="panel-head">
        <div>
          <h2>待审批队列</h2>
          <p class="muted small">
            审批身份：{{ session.approver?.username }} · 作用域
            <span class="mono">{{ session.approver?.tenantId }}/{{ session.approver?.workspaceId }}/{{ session.approver?.agentId }}</span>
            。平台管理员不会自动获得这里的权限。
          </p>
        </div>
        <div class="actions">
          <button type="button" :disabled="loading" data-testid="approvals-refresh" @click="load(true)">刷新待办</button>
        </div>
      </div>
      <p v-if="error" class="notice error" role="alert" data-testid="approval-error">{{ error }}</p>
      <p v-if="notice" class="notice ok" data-testid="approval-notice">{{ notice }}</p>
      <p v-if="loading" class="muted" data-testid="approvals-loading">正在加载待办…</p>
      <p v-else-if="items.length === 0" class="notice info" data-testid="approvals-empty">
        当前没有需要你决定的待审批请求。
      </p>
      <div v-else data-testid="approvals-list">
        <article
          v-for="item in items"
          :key="item.approvalId"
          class="panel"
          :data-testid="`approval-item-${item.approvalId}`"
        >
          <div class="panel-head">
            <div>
              <h3 class="mono">{{ item.toolName }} <span class="badge warn">{{ item.status }}</span></h3>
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
    </section>
  </div>
</template>
