<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { getWorkspace, listConnectorCatalog } from '../api/console';
import { ConsoleApiError } from '../api/http';
import type { ToolCatalogItem, WorkspaceView } from '../api/types';
import { session } from '../stores/session';

const router = useRouter();
const workspace = ref<WorkspaceView | null>(null);
const catalog = ref<ToolCatalogItem[]>([]);
const toolQuery = ref('');
const loading = ref(true);
const error = ref('');

const filteredCatalog = computed(() => {
  const needle = toolQuery.value.trim().toLowerCase();
  if (!needle) return catalog.value;
  return catalog.value.filter((item) => item.name.toLowerCase().includes(needle));
});

function sourceLabel(source: string): string {
  if (source === 'mcp') return 'MCP';
  if (source === 'openapi') return 'OpenAPI';
  return 'HTTP';
}

async function load(): Promise<void> {
  loading.value = true;
  error.value = '';
  try {
    const [workspaceData, catalogData] = await Promise.all([
      getWorkspace(),
      listConnectorCatalog(),
    ]);
    workspace.value = workspaceData;
    catalog.value = catalogData.items;
    if (session.admin) {
      session.admin.approvalEntryAvailable = workspace.value.approvalEntryAvailable;
    }
  } catch (caught) {
    if (caught instanceof ConsoleApiError && caught.status === 401) {
      session.admin = null;
      await router.push('/login');
      return;
    }
    error.value = caught instanceof ConsoleApiError ? caught.message : '工作台加载失败';
  } finally {
    loading.value = false;
  }
}

onMounted(load);
</script>

<template>
  <div data-testid="workbench">
    <header class="page-heading">
      <div>
        <h1>工作台</h1>
        <p class="subtitle">查看当前工作区的数据库健康状态、已授权连接器与模型引用。</p>
      </div>
      <div class="actions">
        <button type="button" :disabled="loading" data-testid="workbench-refresh" @click="load">刷新摘要</button>
      </div>
    </header>
    <div v-if="loading" class="panel muted" data-testid="workbench-loading">正在加载工作区摘要…</div>
    <p v-else-if="error" class="notice error" role="alert" data-testid="workbench-error">{{ error }}</p>
    <template v-else-if="workspace">
      <section class="panel">
        <div class="panel-head">
          <h2>工作区概览</h2>
          <span class="muted small">
            当前作用域：<span class="mono">{{ workspace.tenantId }} / {{ workspace.workspaceId }}</span>
          </span>
        </div>
        <div class="summary-grid">
          <div class="summary-item">
            <span class="summary-label">数据库</span>
            <span class="summary-value">
              <span class="badge" :class="workspace.health.databaseReachable ? 'ok' : 'danger'" data-testid="db-health">
                {{ workspace.health.databaseReachable ? '可达' : '不可达' }}
              </span>
            </span>
            <span class="summary-hint">最近检查：{{ workspace.health.checkedAt }}</span>
          </div>
          <div class="summary-item">
            <span class="summary-label">HTTP 连接器</span>
            <span class="summary-value">{{ workspace.connectors.httpReadOnlyTools }}<span class="unit">只读工具</span></span>
            <span class="summary-hint">{{ workspace.connectors.httpEnabled ? '已启用' : '未启用' }} · 写工具 {{ workspace.connectors.httpWriteTools }}</span>
          </div>
          <div class="summary-item">
            <span class="summary-label">MCP 连接器</span>
            <span class="summary-value">{{ workspace.connectors.mcpReadOnlyTools }}<span class="unit">只读工具</span></span>
            <span class="summary-hint">{{ workspace.connectors.mcpEnabled ? '已启用' : '未启用' }} · 写工具 {{ workspace.connectors.mcpWriteTools }}</span>
          </div>
          <div class="summary-item">
            <span class="summary-label">模型引用</span>
            <div class="chips">
              <span v-for="model in workspace.modelOptions" :key="model" class="chip mono">{{ model }}</span>
            </div>
            <span class="summary-hint">模型端点和密钥由服务端提供</span>
          </div>
        </div>
      </section>
      <section class="panel">
        <div class="panel-head">
          <h2>管理入口</h2>
        </div>
        <div class="entry-list">
          <router-link to="/agents" class="entry-row" data-testid="workbench-agents-link">
            <span>
              <strong>Agent 管理</strong>
              <span class="muted">创建草稿、配置只读工具、发布版本并进入调试</span>
            </span>
            <span class="entry-action">进入</span>
          </router-link>
          <router-link
            v-if="workspace.approvalEntryAvailable"
            to="/approvals/login"
            class="entry-row"
            data-testid="workbench-approvals-link"
          >
            <span>
              <strong>审批</strong>
              <span class="muted">使用独立审批人身份查看并处理待审批请求</span>
            </span>
            <span class="entry-action">进入</span>
          </router-link>
          <div v-else class="entry-row entry-row-disabled" data-testid="no-approval-identity">
            <span>
              <strong>审批</strong>
              <span class="muted">当前未配置独立的审批人身份，审批入口已隐藏。</span>
            </span>
          </div>
        </div>
      </section>
      <section class="panel" data-testid="workbench-catalog">
        <div class="panel-head">
          <h2>连接器目录</h2>
          <span class="muted small">{{ filteredCatalog.length }} 个工具</span>
        </div>
        <label for="workbench-tool-search">按工具名称搜索</label>
        <input
          id="workbench-tool-search"
          v-model="toolQuery"
          type="text"
          title="按工具名称搜索"
          data-testid="workbench-tool-search"
        />
        <p v-if="filteredCatalog.length === 0" class="empty-state" data-testid="workbench-tools-empty">
          {{ catalog.length === 0 ? '当前工作区未配置连接器工具。' : '没有匹配的连接器工具。' }}
        </p>
        <table v-else data-testid="workbench-tools-table">
          <thead>
            <tr>
              <th>工具名称</th>
              <th>来源</th>
              <th>访问类型</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in filteredCatalog" :key="`${item.source}:${item.name}`">
              <td class="mono">{{ item.name }}</td>
              <td>{{ sourceLabel(item.source) }}</td>
              <td>
                <span v-if="item.readOnly" class="badge ok">只读（可绑定）</span>
                <span v-else class="badge warn">写（审批门禁）</span>
              </td>
            </tr>
          </tbody>
        </table>
      </section>
    </template>
  </div>
</template>
