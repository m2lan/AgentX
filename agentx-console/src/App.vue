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
const showApprovalEntry = computed(() => {
  if (isApprover.value) return true;
  return session.admin?.approvalEntryAvailable === true;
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
  <div class="app-shell">
    <header class="topbar">
      <div class="topbar-inner">
        <div class="brand">
          <span class="brand-mark">AX</span>
          <span class="brand-name">AgentX</span>
          <span class="brand-sub">管理控制台</span>
          <span class="badge muted">试点</span>
        </div>
        <nav v-if="isAdmin || isApprover" class="nav" aria-label="主导航">
          <template v-if="isAdmin">
            <router-link to="/" data-testid="nav-workbench">工作台</router-link>
            <router-link to="/agents" data-testid="nav-agents">Agent</router-link>
          </template>
          <router-link
            v-if="showApprovalEntry"
            to="/approvals"
            data-testid="nav-approvals"
          >审批</router-link>
        </nav>
        <div class="session-area">
          <template v-if="isAdmin">
            <span class="session-chip" data-testid="session-chip">
              {{ session.admin?.username }} · {{ session.admin?.tenantId }}/{{ session.admin?.workspaceId }}
            </span>
            <button type="button" class="link-button" data-testid="logout-admin" @click="signOutAdmin">
              退出管理会话
            </button>
          </template>
          <template v-if="isApprover">
            <span class="session-chip approver-chip" data-testid="approver-chip">
              审批人 {{ session.approver?.username }} · {{ session.approver?.agentId }}
            </span>
            <button type="button" class="link-button" data-testid="logout-approver" @click="signOutApprover">
              退出审批会话
            </button>
          </template>
        </div>
      </div>
    </header>
    <main class="main">
      <router-view :key="route.fullPath" />
    </main>
  </div>
</template>
