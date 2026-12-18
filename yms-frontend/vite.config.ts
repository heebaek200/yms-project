import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

const target = 'http://127.0.0.1:8081'

export default defineConfig({
  plugins: [react()],
  server: {
    host: 'localhost',
    port: 5173,
    strictPort: true,
    proxy: {
      '^/api(?:/|$)': {
        target, changeOrigin: false,
        configure(proxy) {
          // 전송 실패 후 Vite 기본 오류 로그가 콜백의 code와 state를 기록하지 않도록 한다.
          proxy.on('error', (_, request) => {
            if (request.url?.startsWith('/api/auth/google/callback?')) {
              request.url = '/api/auth/google/callback'
            }
          })
        },
      },
      '^/ws(?:[?]|$)': { target, changeOrigin: false, ws: true },
    },
  },
})
