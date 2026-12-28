import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

const devBackend = process.env.AGENTX_CONSOLE_DEV_BACKEND || 'http://127.0.0.1:8080';

export default defineConfig({
  plugins: [vue()],
  base: './',
  server: {
    fs: {
      allow: ['..'],
    },
    proxy: {
      '/console/api': devBackend,
      '/v1': devBackend,
    },
  },
  test: {
    environment: 'jsdom',
    include: ['test/**/*.test.ts'],
    globals: true,
  },
});
