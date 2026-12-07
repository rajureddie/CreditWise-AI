import { defineConfig } from 'vite';

const proxy = {
  '/api': `http://127.0.0.1:${process.env.CREDITWISE_PORT || 8080}`,
};

export default defineConfig({
  esbuild: { jsx: 'automatic' },
  server: { host: '127.0.0.1', proxy },
  preview: { host: '127.0.0.1', proxy },
});
