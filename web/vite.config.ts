import { defineConfig } from 'vite';

export default defineConfig({
  server: { proxy: { '/terrain': 'http://localhost:8080', '/ws': { target: 'ws://localhost:8080', ws: true } } },
});
