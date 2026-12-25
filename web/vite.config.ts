import { defineConfig } from 'vite';

export default defineConfig({
  // jar 하나로 실행되도록 화면을 서버 자료 폴더에 만든다
  build: { outDir: '../server/src/main/resources/web', emptyOutDir: true },
  server: { proxy: { '/terrain': 'http://localhost:8080', '/ws': { target: 'ws://localhost:8080', ws: true } } },
});
