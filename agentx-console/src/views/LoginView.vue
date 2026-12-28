<script setup lang="ts">
import { reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ConsoleApiError } from '../api/http';
import { loginAdmin } from '../stores/session';

const route = useRoute();
const router = useRouter();
const form = reactive({ username: '', password: '' });
const error = ref('');
const submitting = ref(false);

async function submit(): Promise<void> {
  error.value = '';
  if (!form.username.trim() || !form.password) {
    error.value = '请输入管理员用户名和密码';
    return;
  }
  submitting.value = true;
  try {
    await loginAdmin(form.username.trim(), form.password);
    const redirect = typeof route.query.redirect === 'string'
      && route.query.redirect.startsWith('/')
      ? route.query.redirect
      : '/';
    await router.push(redirect);
  } catch (caught) {
    form.password = '';
    if (caught instanceof ConsoleApiError) {
      error.value = caught.status === 401
        ? '管理员用户名或密码不正确'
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
  <section class="auth-page" data-testid="login-page">
    <div class="auth-brand">
      <span class="brand-mark">AX</span>
      <span>AgentX 管理控制台</span>
    </div>
    <h1>管理员登录</h1>
    <p class="muted small">
      试点管理员身份由服务端校验，登录后只获得同源 HttpOnly 会话；浏览器不会持有管理员 API Key。
    </p>
    <form @submit.prevent="submit">
      <label for="admin-username">用户名</label>
      <input
        id="admin-username"
        v-model="form.username"
        type="text"
        autocomplete="username"
        data-testid="login-username"
      />
      <label for="admin-password">密码</label>
      <input
        id="admin-password"
        v-model="form.password"
        type="password"
        autocomplete="current-password"
        data-testid="login-password"
      />
      <p v-if="error" class="notice error" role="alert" data-testid="login-error">{{ error }}</p>
      <div class="actions">
        <button type="submit" class="primary" :disabled="submitting" data-testid="login-submit">
          {{ submitting ? '登录中…' : '登录' }}
        </button>
      </div>
    </form>
    <p class="login-note">
      需要审批？<router-link to="/approvals/login" data-testid="approver-login-link">使用独立审批人身份登录</router-link>
    </p>
  </section>
</template>
