import { flushPromises, mount } from '@vue/test-utils';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const push = vi.fn();
const route: { query: Record<string, string> } = { query: {} };
vi.mock('vue-router', () => ({
  useRoute: () => route,
  useRouter: () => ({ push }),
}));
const api = vi.hoisted(() => ({
  getAuthConfig: vi.fn(),
}));
vi.mock('../src/api/console', () => api);
const sessionStore = vi.hoisted(() => ({
  loginAdmin: vi.fn(),
}));
vi.mock('../src/stores/session', () => sessionStore);

import LoginView from '../src/views/LoginView.vue';

describe('LoginView authentication modes', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    route.query = {};
    api.getAuthConfig.mockResolvedValue({
      localEnabled: true,
      oidcEnabled: false,
      oidcDisplayName: null,
    });
  });

  it('shows only the local credential form when OIDC is disabled', async () => {
    const wrapper = mount(LoginView, {
      global: { stubs: { RouterLink: true } },
    });
    await flushPromises();

    expect(api.getAuthConfig).toHaveBeenCalledTimes(1);
    expect(wrapper.find('[data-testid="login-username"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="login-submit"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="oidc-login"]').exists()).toBe(false);
  });

  it('shows only the enterprise SSO button in exclusive OIDC mode', async () => {
    api.getAuthConfig.mockResolvedValue({
      localEnabled: false,
      oidcEnabled: true,
      oidcDisplayName: 'Corp SSO',
    });
    const wrapper = mount(LoginView, {
      global: { stubs: { RouterLink: true } },
    });
    await flushPromises();

    expect(wrapper.find('[data-testid="login-username"]').exists()).toBe(false);
    expect(wrapper.find('[data-testid="login-submit"]').exists()).toBe(false);
    const sso = wrapper.find('[data-testid="oidc-login"]');
    expect(sso.exists()).toBe(true);
    expect(sso.text()).toContain('使用企业 SSO 登录');
    expect(sso.text()).toContain('Corp SSO');
    expect(sso.attributes('href')).toBe('/console/api/auth/oidc/login');
    expect(wrapper.text()).not.toContain('clientSecret');
    expect(wrapper.text()).not.toContain('client_secret');
    expect(wrapper.text()).not.toContain('issuer');
    expect(wrapper.text()).not.toContain('jwks');
  });

  it('shows both login methods when local and OIDC login coexist', async () => {
    api.getAuthConfig.mockResolvedValue({
      localEnabled: true,
      oidcEnabled: true,
      oidcDisplayName: '企业 SSO',
    });
    const wrapper = mount(LoginView, {
      global: { stubs: { RouterLink: true } },
    });
    await flushPromises();

    expect(wrapper.find('[data-testid="login-username"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="oidc-login"]').exists()).toBe(true);
  });

  it('reports when no login method is available', async () => {
    api.getAuthConfig.mockResolvedValue({
      localEnabled: false,
      oidcEnabled: false,
      oidcDisplayName: null,
    });
    const wrapper = mount(LoginView, {
      global: { stubs: { RouterLink: true } },
    });
    await flushPromises();

    expect(wrapper.find('[data-testid="login-unavailable"]').exists()).toBe(true);
    expect(wrapper.find('[data-testid="login-username"]').exists()).toBe(false);
    expect(wrapper.find('[data-testid="oidc-login"]').exists()).toBe(false);
  });
});
