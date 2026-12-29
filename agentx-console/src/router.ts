import { createRouter, createWebHashHistory } from 'vue-router';
import {
  ensureAdmin,
  ensureApprover,
} from './stores/session';

declare module 'vue-router' {
  interface RouteMeta {
    requiresAdmin?: boolean;
    requiresApprover?: boolean;
  }
}

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('./views/LoginView.vue'),
    },
    {
      path: '/',
      name: 'workbench',
      component: () => import('./views/WorkbenchView.vue'),
      meta: { requiresAdmin: true },
    },
    {
      path: '/operations',
      name: 'operations',
      component: () => import('./views/OperationsView.vue'),
      meta: { requiresAdmin: true },
    },
    {
      path: '/agents',
      name: 'agents',
      component: () => import('./views/AgentsView.vue'),
      meta: { requiresAdmin: true },
    },
    {
      path: '/agents/:agentId',
      name: 'agent-detail',
      component: () => import('./views/AgentDetailView.vue'),
      meta: { requiresAdmin: true },
    },
    {
      path: '/knowledge-bases',
      name: 'knowledge-bases',
      component: () => import('./views/KnowledgeBasesView.vue'),
      meta: { requiresAdmin: true },
    },
    {
      path: '/knowledge-bases/:kbId',
      name: 'knowledge-base-detail',
      component: () => import('./views/KnowledgeBaseDetailView.vue'),
      meta: { requiresAdmin: true },
    },
    {
      path: '/approvals/login',
      name: 'approver-login',
      component: () => import('./views/ApproverLoginView.vue'),
    },
    {
      path: '/approvals',
      name: 'approvals',
      component: () => import('./views/ApprovalsView.vue'),
      meta: { requiresApprover: true },
    },
    {
      path: '/audit',
      name: 'audit',
      component: () => import('./views/OperationLogView.vue'),
      meta: { requiresAdmin: true },
    },
    {
      path: '/access-policy',
      name: 'access-policy',
      component: () => import('./views/AccessPolicyView.vue'),
      meta: { requiresAdmin: true },
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/',
    },
  ],
});

router.beforeEach(async (to) => {
  if (to.meta.requiresAdmin) {
    const admin = await ensureAdmin();
    if (!admin) {
      return { path: '/login', query: { redirect: to.fullPath } };
    }
  }
  if (to.meta.requiresApprover) {
    const approver = await ensureApprover();
    if (!approver) {
      return { path: '/approvals/login', query: { redirect: to.fullPath } };
    }
  }
  if (to.path === '/login') {
    const admin = await ensureAdmin();
    if (admin) {
      const redirect = typeof to.query.redirect === 'string'
        && to.query.redirect.startsWith('/')
        ? to.query.redirect
        : '/';
      return redirect;
    }
  }
  if (to.path === '/approvals/login') {
    const approver = await ensureApprover();
    if (approver) {
      return '/approvals';
    }
  }
  return true;
});
