<script setup lang="ts">
import { reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ConsoleApiError } from '../api/http';
import { loginApprover } from '../stores/session';

const route = useRoute();
const router = useRouter();
const form = reactive({ username: '', password: '' });
const error = ref('');
const submitting = ref(false);

async function submit(): Promise<void> {
  error.value = '';
  if (!form.username.trim() || !form.password) {
    error.value = '请输入审批人用户名和密码';
    return;
  }
  submitting.value = true;
  try {
    await loginApprover(form.username.trim(), form.password);
    const redirect = typeof route.query.redirect === 'string'
      && route.query.redirect.startsWith('/')
      ? route.query.redirect
      : '/approvals';
    await router.push(redirect);
  } catch (caught) {
    form.password = '';
    if (caught instanceof ConsoleApiError) {
      error.value = caught.status === 401
        ? '审批人用户名或密码不正确，或没有可用的审批身份'
        : caught.message;
    } else {
      error.value = '登录失败，请稍后重试';
    }
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <section class="auth-page" data-testid="approver-login-page">
    <div class="auth-brand">
      <span class="brand-mark">AX</span>
      <span>AgentX 管理控制台</span>
    </div>
    <h1>独立审批人登录</h1>
    <p class="muted small">
      审批身份与平台管理员完全分离：管理员会话不会自动获得审批权限，审批人也不能进入 Agent 编辑页面。
    </p>
    <form @submit.prevent="submit">
      <label for="approver-username">审批人用户名</label>
      <input
        id="approver-username"
        v-model="form.username"
        type="text"
        autocomplete="username"
        data-testid="approver-username"
      />
      <label for="approver-password">密码</label>
      <input
        id="approver-password"
        v-model="form.password"
        type="password"
        autocomplete="current-password"
        data-testid="approver-password"
      />
      <p v-if="error" class="notice error" role="alert" data-testid="approver-login-error">{{ error }}</p>
      <div class="actions">
        <button type="submit" class="primary" :disabled="submitting" data-testid="approver-login-submit">
          {{ submitting ? '登录中…' : '登录审批身份' }}
        </button>
        <router-link to="/login">返回管理员登录</router-link>
      </div>
    </form>
  </section>
</template>
