<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { getOperationsOverview } from '../api/console';
import { ConsoleApiError } from '../api/http';
import type { OperationsOverview } from '../api/types';
import { session } from '../stores/session';

const router = useRouter();
const overview = ref<OperationsOverview | null>(null);
const loading = ref(true);
const refreshing = ref(false);
const error = ref('');

const statusLabels: Record<string, string> = {
  queued: '排队中',
  running: '运行中',
  succeeded: '成功',
  failed: '失败',
  cancelled: '已取消',
  pending: '待审批',
  approved: '已批准',
  rejected: '已拒绝',
  expired: '已过期',
  executed: '已执行',
  parsing: '解析中',
  chunking: '分块中',
  indexing: '索引中',
  ready: '就绪',
};

const runEntries = computed(() => sortedEntries(overview.value?.runsByStatus));
const approvalEntries = computed(() => sortedEntries(overview.value?.approvalsByStatus));
const knowledgeEntries = computed(() => sortedEntries(overview.value?.knowledgeDocumentsByStatus));

function sortedEntries(source?: Record<string, number>): [string, number][] {
  return Object.entries(source ?? {}).sort(([left], [right]) => left.localeCompare(right));
}

function label(status: string): string {
  return statusLabels[status] ?? status;
}

async function load(refresh = false): Promise<void> {
  if (refresh) {
    refreshing.value = true;
  } else {
    loading.value = true;
  }
  error.value = '';
  try {
    overview.value = await getOperationsOverview();
  } catch (caught) {
    if (caught instanceof ConsoleApiError && caught.status === 401) {
      session.admin = null;
      void router.push('/login');
      return;
    }
    error.value = caught instanceof ConsoleApiError ? caught.message : '运维概览加载失败';
  } finally {
    loading.value = false;
    refreshing.value = false;
  }
}

onMounted(() => { void load(); });
</script>

<template>
  <section class="panel" data-testid="operations-view">
    <div class="panel-head">
      <h2>运维概览</h2>
      <button
        type="button"
        data-testid="operations-refresh"
        :disabled="loading || refreshing"
        @click="load(true)"
      >
        {{ refreshing ? '刷新中…' : '刷新' }}
      </button>
    </div>
    <p class="muted small">只读视图，仅展示当前会话租户/工作区作用域内的状态计数与投递健康。</p>
    <p v-if="error" class="notice error" role="alert" data-testid="operations-error">{{ error }}</p>
    <p v-if="loading" class="muted" data-testid="operations-loading">正在加载运维概览…</p>

    <template v-if="overview">
      <div class="chips" data-testid="operations-scope">
        <span class="chip mono">{{ overview.tenantId }}/{{ overview.workspaceId }}</span>
        <span class="badge" :class="overview.database.reachable ? 'ok' : 'warn'" data-testid="operations-database">
          数据库：{{ overview.database.reachable ? '健康' : '不可达' }}
        </span>
      </div>

      <div class="subpanel" data-testid="operations-runs">
        <h4>Run 状态</h4>
        <p v-if="runEntries.length === 0" class="muted small">暂无 Run。</p>
        <div v-else class="chips">
          <span v-for="[status, count] in runEntries" :key="status" class="chip">
            {{ label(status) }}：{{ count }}
          </span>
        </div>
      </div>

      <div class="subpanel" data-testid="operations-workers">
        <h4>Worker 租约</h4>
        <div class="chips">
          <span class="chip">本实例并发：{{ overview.workers.configuredConcurrency }}</span>
          <span class="chip">活跃租约：{{ overview.workers.leasedRuns }}</span>
          <span class="chip">过期租约：{{ overview.workers.expiredLeases }}</span>
          <span class="chip">排队：{{ overview.workers.queuedRuns }}</span>
        </div>
      </div>

      <div class="subpanel" data-testid="operations-approvals">
        <h4>审批状态</h4>
        <p v-if="approvalEntries.length === 0" class="muted small">暂无审批。</p>
        <div v-else class="chips">
          <span v-for="[status, count] in approvalEntries" :key="status" class="chip">
            {{ label(status) }}：{{ count }}
          </span>
        </div>
      </div>

      <div class="subpanel" data-testid="operations-knowledge">
        <h4>知识库文档状态</h4>
        <p v-if="knowledgeEntries.length === 0" class="muted small">暂无知识库文档。</p>
        <div v-else class="chips">
          <span v-for="[status, count] in knowledgeEntries" :key="status" class="chip">
            {{ label(status) }}：{{ count }}
          </span>
        </div>
      </div>

      <div class="subpanel" data-testid="operations-alerts">
        <h4>当前告警评估</h4>
        <p v-if="overview.alerts.alerts.length === 0" class="muted small">当前无触发告警。</p>
        <ul v-else>
          <li v-for="rule in overview.alerts.alerts" :key="rule.name">
            {{ rule.name }}：{{ rule.value }} / 阈值 {{ rule.threshold }}
          </li>
        </ul>
      </div>

      <div class="subpanel" data-testid="operations-siem-cursor">
        <h4>SIEM 投递游标</h4>
        <div class="chips">
          <span class="chip">游标存在：{{ overview.siemCursor.cursorPresent ? '是' : '否' }}</span>
          <span class="chip">租约活跃：{{ overview.siemCursor.leaseActive ? '是' : '否' }}</span>
          <span v-if="overview.siemCursor.updatedAt" class="chip">
            更新于 {{ overview.siemCursor.updatedAt }}
          </span>
        </div>
      </div>

      <div class="subpanel" data-testid="operations-deliveries">
        <h4>各通道最近投递健康</h4>
        <p v-if="overview.deliveries.length === 0" class="muted small">暂无投递记录。</p>
        <table v-else>
          <thead>
            <tr><th>通道</th><th>最近状态</th><th>连续失败</th><th>错误码</th><th>最近成功</th><th>最近尝试</th></tr>
          </thead>
          <tbody>
            <tr v-for="delivery in overview.deliveries" :key="delivery.channel">
              <td class="mono">
                {{ delivery.channel }}
                <span v-if="delivery.systemScoped" class="badge">系统</span>
              </td>
              <td>
                <span class="badge" :class="delivery.lastStatus === 'SUCCESS' ? 'ok' : 'warn'">
                  {{ delivery.lastStatus }}
                </span>
              </td>
              <td>{{ delivery.consecutiveFailures }}</td>
              <td class="small">{{ delivery.lastErrorCode ?? '—' }}</td>
              <td class="small muted">{{ delivery.lastSuccessAt ?? '—' }}</td>
              <td class="small muted">{{ delivery.lastAttemptAt }}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="subpanel" data-testid="operations-cost">
        <h4>成本汇总（最近 24 小时）</h4>
        <p class="small muted">{{ overview.cost.from }} → {{ overview.cost.to }} · 事件 {{ overview.cost.events }}</p>
        <p v-if="Object.keys(overview.cost.totalByCurrency).length === 0" class="muted small">该时间窗暂无成本记录。</p>
        <div v-else class="chips">
          <span v-for="(total, currency) in overview.cost.totalByCurrency" :key="currency" class="chip mono">
            {{ currency }} {{ total }}
          </span>
        </div>
      </div>
    </template>
  </section>
</template>
