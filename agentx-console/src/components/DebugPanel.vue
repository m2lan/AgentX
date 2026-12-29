<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { issueDebugToken } from '../api/console';
import { ConsoleApiError } from '../api/http';
import type { AgentView } from '../api/types';
import {
  AgentXEmbedClient,
  AgentXEmbedError,
  type RunEvent,
  type RunView,
} from '../lib/embed';
import { session } from '../stores/session';

const TOKEN_REFRESH_SKEW_MS = 30_000;

const props = defineProps<{
  agent: AgentView;
  csrfToken: string;
}>();

const router = useRouter();
const client = ref<AgentXEmbedClient | null>(null);
const runs = ref<RunView[]>([]);
const selectedRunId = ref<string | null>(null);
const selectedRun = ref<RunView | null>(null);
const events = ref<RunEvent[]>([]);
const lastSequence = ref(0);
const debugSessionId = ref<string | null>(null);
const input = ref('');
const streaming = ref(false);
const sending = ref(false);
const cancelling = ref(false);
const replaying = ref(false);
const loadingRuns = ref(false);
const error = ref('');
const notice = ref('');
let abortController: AbortController | null = null;
let lazyClient: Promise<AgentXEmbedClient> | null = null;
let clientExpiresAt: number | null = null;
let unmounted = false;

onBeforeUnmount(() => {
  unmounted = true;
  if (abortController) {
    abortController.abort();
    abortController = null;
  }
});

const published = computed(() => props.agent.published !== null);
const canCancel = computed(() => selectedRun.value !== null
  && (selectedRun.value.status === 'queued' || selectedRun.value.status === 'running'));

function describeError(caught: unknown): string {
  if (caught instanceof AgentXEmbedError) {
    return `${caught.message}${caught.status ? `（HTTP ${caught.status}）` : ''}`;
  }
  if (caught instanceof ConsoleApiError) {
    if (caught.status === 401) return '调试会话或管理员会话已过期，请重新登录';
    return caught.message;
  }
  return '调试请求失败';
}

function handleAuthError(caught: unknown): boolean {
  if (caught instanceof ConsoleApiError && caught.status === 401) {
    session.admin = null;
    void router.push('/login');
    return true;
  }
  return false;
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
      const issued = await issueDebugToken(props.agent.agentId, props.csrfToken);
      const parsedExpiry = Date.parse(issued.expiresAt);
      clientExpiresAt = Number.isFinite(parsedExpiry) ? parsedExpiry : null;
      // The embed token stays in memory for this component only.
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

function upsertRun(run: RunView): void {
  const index = runs.value.findIndex((item) => item.runId === run.runId);
  if (index >= 0) {
    runs.value.splice(index, 1, run);
  } else {
    runs.value.unshift(run);
  }
  if (selectedRunId.value === run.runId) {
    selectedRun.value = run;
  }
}

function appendEvent(event: RunEvent): void {
  if (typeof event.sequence !== 'number' || event.sequence <= lastSequence.value) return;
  events.value = [...events.value, event].sort((left, right) => left.sequence - right.sequence);
  lastSequence.value = event.sequence;
}

function eventDetail(event: RunEvent): string {
  const raw = event.data;
  const data = (raw && typeof raw === 'object' ? raw : {}) as Record<string, unknown>;
  const parts: string[] = [];
  for (const key of ['toolName', 'toolCallId', 'approvalId', 'status']) {
    if (data[key] !== undefined && data[key] !== null) {
      parts.push(`${key}=${String(data[key])}`);
    }
  }
  if (Array.isArray(data.citations)) {
    parts.push(`citations=${data.citations.length}`);
  }
  if (typeof event.text === 'string' && event.text) parts.push(event.text);
  if (typeof event.error === 'string' && event.error) parts.push(event.error);
  return parts.join(' · ');
}

async function loadRuns(): Promise<void> {
  if (!published.value) return;
  loadingRuns.value = true;
  try {
    const page = await withFreshClient((active) => active.listOwnedRuns({ limit: 50 }));
    runs.value = page.items;
    if (selectedRunId.value === null) {
      selectedRunId.value = null;
      selectedRun.value = null;
    } else {
      const current = page.items.find((item) => item.runId === selectedRunId.value);
      if (current) selectedRun.value = current;
    }
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = describeError(caught);
  } finally {
    loadingRuns.value = false;
  }
}

async function replay(runId: string): Promise<void> {
  const persisted = await withFreshClient((active) => active.listEvents(runId, { after: 0 }));
  events.value = [];
  lastSequence.value = 0;
  for (const event of persisted) appendEvent(event);
  const latest = await withFreshClient((active) => active.getRun(runId));
  upsertRun(latest);
  selectedRunId.value = runId;
  selectedRun.value = latest;
}

async function selectRun(runId: string): Promise<void> {
  error.value = '';
  notice.value = '';
  selectedRunId.value = runId;
  selectedRun.value = runs.value.find((item) => item.runId === runId) ?? null;
  try {
    await replay(runId);
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = describeError(caught);
  }
}

async function streamRun(runId: string): Promise<void> {
  let active: AgentXEmbedClient;
  try {
    active = await ensureClient(false);
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = describeError(caught);
    return;
  }
  abortController = new AbortController();
  streaming.value = true;
  let streamUnauthorized = false;
  try {
    for await (const event of active.streamRun(runId, { signal: abortController.signal })) {
      appendEvent(event);
    }
  } catch (caught) {
    if (caught instanceof AgentXEmbedError && caught.status === 401) {
      streamUnauthorized = true;
      client.value = null;
      clientExpiresAt = null;
    } else if (!(caught instanceof DOMException && caught.name === 'AbortError')) {
      error.value = `事件流中断：${describeError(caught)}。可使用“回放事件”读取服务端已持久化的事件。`;
    }
  } finally {
    streaming.value = false;
    abortController = null;
  }
  if (unmounted) return;
  if (streamUnauthorized) {
    try {
      await replay(runId);
      return;
    } catch (caught) {
      if (handleAuthError(caught)) return;
      error.value = `事件流中断：${describeError(caught)}。可使用“回放事件”读取服务端已持久化的事件。`;
      return;
    }
  }
  try {
    const latest = await withFreshClient((clientRef) => clientRef.getRun(runId));
    upsertRun(latest);
    selectedRunId.value = runId;
    selectedRun.value = latest;
  } catch (caught) {
    if (handleAuthError(caught)) return;
    if (!error.value) error.value = describeError(caught);
  }
}

async function startDebug(): Promise<void> {
  error.value = '';
  notice.value = '';
  const message = input.value.trim();
  if (!message) {
    error.value = '请输入调试消息';
    return;
  }
  sending.value = true;
  try {
    if (!debugSessionId.value) {
      const created = await withFreshClient((active) =>
        active.createSession({ title: `console debug ${props.agent.agentId}` }));
      debugSessionId.value = created.sessionId;
    }
    const sessionId = debugSessionId.value;
    const run = await withFreshClient((active) => active.startRun(sessionId, message));
    input.value = '';
    upsertRun(run);
    selectedRunId.value = run.runId;
    selectedRun.value = run;
    events.value = [];
    lastSequence.value = 0;
    notice.value = `已创建运行 ${run.runId}，固定版本 ${run.agentVersion ?? '未托管'}`;
    sending.value = false;
    await streamRun(run.runId);
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = describeError(caught);
  } finally {
    sending.value = false;
  }
}

async function cancelRun(): Promise<void> {
  if (!selectedRunId.value) return;
  error.value = '';
  cancelling.value = true;
  const runId = selectedRunId.value;
  try {
    const cancelled = await withFreshClient((active) => active.cancelRun(runId));
    upsertRun(cancelled);
    if (abortController) abortController.abort();
    await replay(runId);
    notice.value = `运行已取消：${cancelled.runId}`;
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = describeError(caught);
  } finally {
    cancelling.value = false;
  }
}

async function replaySelected(): Promise<void> {
  if (!selectedRunId.value) return;
  error.value = '';
  replaying.value = true;
  try {
    await replay(selectedRunId.value);
    notice.value = '已从服务端回放事件';
  } catch (caught) {
    if (handleAuthError(caught)) return;
    error.value = describeError(caught);
  } finally {
    replaying.value = false;
  }
}

function newDebugSession(): void {
  debugSessionId.value = null;
  notice.value = '已切换到新的调试会话，下一条消息会创建新会话';
}

watch(
  () => props.agent.published?.version,
  (version) => {
    if (version) {
      void loadRuns();
    }
  },
  { immediate: true },
);

defineExpose({ startDebug, replaySelected, cancelRun, loadRuns });
</script>

<template>
  <section class="panel" data-testid="debug-panel">
    <div class="panel-head">
      <h3>调试对话</h3>
      <div class="actions">
        <button type="button" data-testid="debug-new-session" :disabled="!published || streaming" @click="newDebugSession">
          新建调试会话
        </button>
        <button type="button" data-testid="debug-refresh" :disabled="!published || loadingRuns" @click="loadRuns">
          {{ loadingRuns ? '加载中…' : '刷新运行列表' }}
        </button>
      </div>
    </div>
    <p class="muted small">
      调试使用受限的短时嵌入身份（不含管理员或审批角色），只通过公开 SDK 接口发起会话、发送、取消、回放事件。
    </p>
    <p v-if="!published" class="notice info" data-testid="debug-unpublished">
      当前 Agent 尚未发布，发布后即可用固定版本进行调试。
    </p>
    <template v-else>
      <label for="debug-message">调试消息</label>
      <textarea
        id="debug-message"
        v-model="input"
        data-testid="debug-message"
        title="输入将被调试 Agent 接收的消息"
      ></textarea>
      <div class="actions">
        <button type="button" class="primary" data-testid="debug-start" :disabled="sending || streaming" @click="startDebug">
          {{ sending || streaming ? '处理中…' : '发送调试消息' }}
        </button>
        <button type="button" class="danger" data-testid="debug-cancel" :disabled="!canCancel || cancelling" @click="cancelRun">
          取消运行
        </button>
        <button type="button" data-testid="debug-replay" :disabled="!selectedRunId || replaying" @click="replaySelected">
          回放事件
        </button>
        <span v-if="streaming" class="badge warn" data-testid="debug-streaming">事件流接收中</span>
      </div>
      <p v-if="error" class="notice error" role="alert" data-testid="debug-error">{{ error }}</p>
      <p v-if="notice" class="notice ok" data-testid="debug-notice">{{ notice }}</p>
      <div v-if="selectedRun" class="subpanel" data-testid="debug-run-detail">
        <div class="chips">
          <span class="chip mono" data-testid="debug-run-id">{{ selectedRun.runId }}</span>
          <span class="badge" data-testid="debug-status">{{ selectedRun.status }}</span>
          <span class="badge" data-testid="debug-version">
            版本 {{ selectedRun.agentVersion === null || selectedRun.agentVersion === undefined
              ? '未托管' : 'v' + selectedRun.agentVersion }}
          </span>
          <span class="badge" data-testid="debug-last-sequence">最后事件序 {{ lastSequence }}</span>
        </div>
        <label>最终回复</label>
        <pre data-testid="debug-reply">{{ selectedRun.reply ?? '（暂无）' }}</pre>
        <label>来源引用</label>
        <div data-testid="debug-citations">
          <p v-if="!selectedRun.citations || selectedRun.citations.length === 0" class="muted small">
            暂无引用
          </p>
          <div
            v-for="(citation, index) in selectedRun.citations ?? []"
            :key="`${citation.chunkId}-${index}`"
            class="event-row"
            :data-testid="`debug-citation-${index}`"
          >
            <strong>{{ citation.documentName }}</strong>
            <span>{{ citation.headingPath }}</span>
            <span class="mono">{{ citation.locator }}</span>
            <span>{{ citation.excerpt }}</span>
          </div>
        </div>
        <p v-if="selectedRun.error" class="notice error" data-testid="debug-run-error">{{ selectedRun.error }}</p>
        <label>运行事件（有序）</label>
        <div data-testid="debug-events">
          <p v-if="events.length === 0" class="muted small">暂无事件</p>
          <div
            v-for="event in events"
            :key="event.sequence"
            class="event-row"
            :data-testid="`debug-event-${event.sequence}`"
          >
            <span class="mono">#{{ event.sequence }}</span>
            <span class="mono">{{ event.type }}</span>
            <span>{{ eventDetail(event) }}</span>
          </div>
        </div>
      </div>
      <div class="subpanel" data-testid="debug-runs">
        <div class="panel-head">
          <h4>我的调试运行</h4>
          <span class="muted small">{{ runs.length }} 条</span>
        </div>
        <p v-if="runs.length === 0" class="muted small" data-testid="debug-runs-empty">还没有运行记录</p>
        <table v-else>
          <thead>
            <tr><th>Run</th><th>状态</th><th>版本</th><th>创建时间</th><th></th></tr>
          </thead>
          <tbody>
            <tr
              v-for="run in runs"
              :key="run.runId"
              class="run-row"
              :class="{ selected: run.runId === selectedRunId }"
              :data-testid="`debug-run-${run.runId}`"
            >
              <td class="mono small">{{ run.runId }}</td>
              <td><span class="badge">{{ run.status }}</span></td>
              <td>{{ run.agentVersion === null || run.agentVersion === undefined ? '未托管' : 'v' + run.agentVersion }}</td>
              <td class="small muted">{{ run.createdAt }}</td>
              <td><button type="button" class="link-button" @click="selectRun(run.runId)">查看并回放</button></td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>
