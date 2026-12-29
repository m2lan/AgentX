<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { listConsoleAudit } from '../api/console';
import { ConsoleApiError } from '../api/http';
import type { ConsoleAuditEntry } from '../api/types';
import { session } from '../stores/session';

const router = useRouter();
const items = ref<ConsoleAuditEntry[]>([]);
const nextCursor = ref<string | null>(null);
const loading = ref(true);
const loadingMore = ref(false);
const error = ref('');
const ACTION_LABELS: Record<string, string> = {
  login: '登录',
  logout: '登出',
  'agent.create': '创建 Agent',
  'agent.update_draft': '更新草稿',
  'agent.publish': '发布版本',
  'agent.restore_version': '恢复版本到草稿',
  'agent.archive': '归档 Agent',
  'agent.restore': '恢复 Agent',
  'policy.change': '访问策略变更',
  'execution.resolve': '人工核销',
};

function actionLabel(action: string): string {
  return ACTION_LABELS[action] ?? action;
}

async function load(reset = true): Promise<void> {
  if (reset) {
    loading.value = true;
    error.value = '';
  } else {
    loadingMore.value = true;
  }
  try {
    const page = await listConsoleAudit(50, reset ? undefined : nextCursor.value ?? undefined);
    items.value = reset ? page.items : [...items.value, ...page.items];
    nextCursor.value = page.nextCursor;
  } catch (caught) {
    if (caught instanceof ConsoleApiError && caught.status === 401) {
      session.admin = null;
      await router.push('/login');
      return;
    }
    error.value = caught instanceof ConsoleApiError ? caught.message : '操作日志加载失败';
  } finally {
    loading.value = false;
    loadingMore.value = false;
  }
}

onMounted(() => { void load(true); });
</script>

<template>
  <div data-testid="operation-log-page">
    <header class="page-heading">
      <div>
        <h1>操作日志</h1>
        <p class="subtitle">
          只读管理审计：仅记录管理员、审批人、时间、作用域、动作与结果，不记录口令、令牌、提示词或请求正文。
        </p>
      </div>
      <div class="actions">
        <button type="button" :disabled="loading" data-testid="audit-refresh" @click="load(true)">
          刷新日志
        </button>
      </div>
    </header>
    <p v-if="error" class="notice error" role="alert" data-testid="audit-error">{{ error }}</p>
    <div v-if="loading" class="panel empty-state" data-testid="audit-loading">正在加载操作日志…</div>
    <div v-else-if="items.length === 0" class="panel empty-state" data-testid="audit-empty">
      当前作用域还没有管理操作记录。
    </div>
    <div v-else class="panel audit-list" data-testid="audit-list">
      <article
        v-for="item in items"
        :key="item.auditId"
        class="audit-row"
        :data-testid="`audit-item-${item.auditId}`"
      >
        <div class="panel-head">
          <div>
            <strong>{{ actionLabel(item.action) }}</strong>
            <span class="mono muted small"> {{ item.action }}</span>
          </div>
          <span class="badge" :class="item.result === 'success' ? 'ok' : 'warn'">{{ item.result }}</span>
        </div>
        <div class="audit-meta">
          <span>操作人 <strong>{{ item.username }}</strong></span>
          <span>角色 <span class="mono">{{ item.roles.join(' / ') || '—' }}</span></span>
          <span>时间 {{ item.occurredAt }}</span>
          <span>作用域 <span class="mono">{{ item.tenantId }}/{{ item.workspaceId }}</span></span>
          <span>目标 <span class="mono">{{ item.targetType }}/{{ item.targetId }}</span></span>
        </div>
      </article>
      <div v-if="nextCursor" class="actions">
        <button
          type="button"
          :disabled="loadingMore"
          data-testid="audit-load-more"
          @click="load(false)"
        >{{ loadingMore ? '加载中…' : '加载更多' }}</button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.audit-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 22px;
  color: var(--ink-2);
  font-size: 13px;
}

.audit-row {
  padding: 14px 0;
  border-bottom: 1px solid var(--line);
}

.audit-row:last-of-type {
  border-bottom: 0;
}
</style>
