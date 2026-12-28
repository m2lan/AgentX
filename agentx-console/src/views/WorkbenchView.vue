<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { getWorkspace } from '../api/console';
import { ConsoleApiError } from '../api/http';
import type { WorkspaceView } from '../api/types';
import { session } from '../stores/session';

const router = useRouter();
const workspace = ref<WorkspaceView | null>(null);
const loading = ref(true);
const error = ref('');

async function load(): Promise<void> {
  loading.value = true;
  error.value = '';
  try {
    workspace.value = await getWorkspace();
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
        <div class="eyebrow">Overview</div>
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
      <section class="panel hero-panel">
        <div>
          <div class="eyebrow">当前作用域</div>
          <p class="scope-line">
            <span class="mono">{{ workspace.tenantId }}</span>
            <span class="scope-sep">/</span>
            <span class="mono">{{ workspace.workspaceId }}</span>
          </p>
          <p class="muted small">所有列表和工具目录都只读取这个作用域。</p>
        </div>
        <div class="actions">
          <router-link to="/agents" class="button-link primary" data-testid="workbench-agents-link">管理 Agent</router-link>
          <router-link
            v-if="workspace.approvalEntryAvailable"
            to="/approvals/login"
            class="button-link"
            data-testid="workbench-approvals-link"
          >进入审批</router-link>
          <span v-if="!workspace.approvalEntryAvailable" class="muted small" data-testid="no-approval-identity">
            当前未配置独立的审批人身份，审批入口已隐藏。
          </span>
        </div>
      </section>
      <div class="grid-cards">
        <div class="panel metric-card">
          <h3>数据库</h3>
          <p class="stat">
            <span class="badge" :class="workspace.health.databaseReachable ? 'ok' : 'danger'" data-testid="db-health">
              {{ workspace.health.databaseReachable ? '可达' : '不可达' }}
            </span>
          </p>
          <p class="muted small">最近检查：{{ workspace.health.checkedAt }}</p>
        </div>
        <div class="panel metric-card">
          <h3>HTTP 连接器</h3>
          <p class="stat">{{ workspace.connectors.httpReadOnlyTools }} <span class="small muted">只读工具</span></p>
          <p class="muted small">
            {{ workspace.connectors.httpEnabled ? '已启用' : '未启用' }} · 写工具 {{ workspace.connectors.httpWriteTools }}
          </p>
        </div>
        <div class="panel metric-card">
          <h3>MCP 连接器</h3>
          <p class="stat">{{ workspace.connectors.mcpReadOnlyTools }} <span class="small muted">只读工具</span></p>
          <p class="muted small">
            {{ workspace.connectors.mcpEnabled ? '已启用' : '未启用' }} · 写工具 {{ workspace.connectors.mcpWriteTools }}
          </p>
        </div>
        <div class="panel metric-card">
          <h3>模型引用</h3>
          <div class="chips">
            <span v-for="model in workspace.modelOptions" :key="model" class="chip mono">{{ model }}</span>
          </div>
          <p class="muted small">模型端点和密钥由服务端提供，控制台不保存模型配置。</p>
        </div>
      </div>
    </template>
  </div>
</template>
