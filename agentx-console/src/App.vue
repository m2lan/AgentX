<script setup lang="ts">
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
  logoutAdmin,
  logoutApprover,
  session,
} from './stores/session';

const route = useRoute();
const router = useRouter();

const isAdmin = computed(() => session.admin !== null);
const isApprover = computed(() => session.approver !== null);
const adminRoles = computed(() => session.admin?.roles ?? []);
const canReadAudit = computed(() => adminRoles.value.some((role) =>
  role === 'platform_admin' || role === 'workspace_admin' || role === 'auditor'));
const canViewPolicy = computed(() => adminRoles.value.some((role) =>
  role === 'platform_admin' || role === 'auditor'));
const roleLabel = computed(() => {
  const labels: Record<string, string> = {
    platform_admin: '平台管理员',
    workspace_admin: '工作区管理员',
    auditor: '审计员',
    approver: '审批人',
  };
  return adminRoles.value.map((role) => labels[role] ?? role).join(' / ');
});
const showApprovalEntry = computed(() => {
  if (isApprover.value) return true;
  return session.admin?.approvalEntryAvailable === true;
});
const showShell = computed(() => (isAdmin.value || isApprover.value)
  && route.name !== 'login'
  && route.name !== 'approver-login');
const pageLabel = computed(() => {
  switch (route.name) {
    case 'workbench':
      return '工作台';
    case 'operations':
      return '运维概览';
    case 'agents':
      return 'Agent 管理';
    case 'agent-detail':
      return 'Agent 配置';
    case 'knowledge-bases':
      return '知识库';
    case 'knowledge-base-detail':
      return '知识库详情';
    case 'approvals':
      return '审批';
    case 'audit':
      return '操作日志';
    case 'access-policy':
      return '访问策略';
    default:
      return '管理控制台';
  }
});

async function signOutAdmin(): Promise<void> {
  await logoutAdmin();
  await router.push('/login');
}

async function signOutApprover(): Promise<void> {
  await logoutApprover();
  await router.push('/approvals/login');
}
</script>

<template>
  <div v-if="showShell" class="app-shell">
    <aside class="sidebar">
      <div class="sidebar-brand">
        <span class="brand-mark">AX</span>
        <div>
          <div class="brand-title">AgentX</div>
          <div class="brand-caption">管理控制台</div>
        </div>
      </div>
      <nav class="side-nav" aria-label="主导航">
        <div class="nav-group-title">工作区</div>
        <template v-if="isAdmin">
          <router-link to="/" data-testid="nav-workbench">工作台</router-link>
          <router-link
            to="/operations"
            data-testid="nav-operations"
          >运维概览</router-link>
          <router-link to="/agents" data-testid="nav-agents">Agent 管理</router-link>
          <router-link
            to="/knowledge-bases"
            data-testid="nav-knowledge-bases"
          >知识库</router-link>
          <router-link
            v-if="canReadAudit"
            to="/audit"
            data-testid="nav-audit"
          >操作日志</router-link>
          <router-link
            v-if="canViewPolicy"
            to="/access-policy"
            data-testid="nav-access-policy"
          >访问策略</router-link>
        </template>
        <router-link
          v-if="showApprovalEntry"
          to="/approvals"
          data-testid="nav-approvals"
        >审批</router-link>
      </nav>
      <div class="sidebar-footer">v0.303 · 无状态 OIDC</div>
    </aside>
    <div class="workspace">
      <header class="topbar">
        <div class="topbar-title">{{ pageLabel }}</div>
        <div class="session-area">
          <template v-if="isAdmin">
            <span class="session-chip" data-testid="session-chip">
              <span class="session-label">管理员</span>
              {{ session.admin?.username }}
              <span v-if="roleLabel" class="role-sep">· {{ roleLabel }}</span>
              <span class="session-sep">/</span>
              <span class="mono">{{ session.admin?.tenantId }}/{{ session.admin?.workspaceId }}</span>
            </span>
            <button type="button" class="link-button" data-testid="logout-admin" @click="signOutAdmin">
              退出
            </button>
          </template>
          <template v-if="isApprover">
            <span class="session-chip approver-chip" data-testid="approver-chip">
              <span class="session-label">审批人</span>
              {{ session.approver?.username }} · {{ session.approver?.agentId }}
            </span>
            <button type="button" class="link-button" data-testid="logout-approver" @click="signOutApprover">
              退出
            </button>
          </template>
        </div>
      </header>
      <main class="main">
        <router-view :key="route.fullPath" />
      </main>
    </div>
  </div>
  <div v-else class="auth-shell">
    <router-view :key="route.fullPath" />
  </div>
</template>
